package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.BuildingKindDto;
import com.github.retro_game.retro_game.dto.CoordinatesDto;
import com.github.retro_game.retro_game.dto.CoordinatesKindDto;
import com.github.retro_game.retro_game.dto.FlightErrorDto;
import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.ResourcesDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.CombatResult;
import com.github.retro_game.retro_game.entity.Coordinates;
import com.github.retro_game.retro_game.entity.CoordinatesKind;
import com.github.retro_game.retro_game.entity.DebrisField;
import com.github.retro_game.retro_game.entity.DebrisFieldKey;
import com.github.retro_game.retro_game.entity.Flight;
import com.github.retro_game.retro_game.entity.HarvestReport;
import com.github.retro_game.retro_game.entity.OtherReport;
import com.github.retro_game.retro_game.entity.OtherReportKind;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.TransportKind;
import com.github.retro_game.retro_game.entity.TransportReport;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.DebrisFieldRepository;
import com.github.retro_game.retro_game.repository.EspionageReportRepository;
import com.github.retro_game.retro_game.repository.EventRepository;
import com.github.retro_game.retro_game.repository.FlightRepository;
import com.github.retro_game.retro_game.repository.HarvestReportRepository;
import com.github.retro_game.retro_game.repository.OtherReportRepository;
import com.github.retro_game.retro_game.repository.SimplifiedCombatReportRepository;
import com.github.retro_game.retro_game.repository.TransportReportRepository;
import com.github.retro_game.retro_game.repository.UserRepository;
import com.github.retro_game.retro_game.service.ActivityService;
import com.github.retro_game.retro_game.service.ReportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static com.github.retro_game.retro_game.integration.Flights.assertResources;
import static com.github.retro_game.retro_game.integration.Flights.between;
import static com.github.retro_game.retro_game.integration.Flights.moonAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// Missions from sending the fleet to its return. The fleets fly between moons, which produce nothing, so the
// resources are exact.
public class FlightIntegrationTest extends IntegrationTest {
  // Distance 1005 at speed 5000: 35000 / 10 * sqrt(10 * 1005 / 5000) + 10.
  private static final Duration SMALL_CARGO_DURATION = Duration.ofSeconds(4972);

  @Autowired
  private ActivityService activityService;
  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private DebrisFieldRepository debrisFieldRepository;
  @Autowired
  private EspionageReportRepository espionageReportRepository;
  @Autowired
  private EventRepository eventRepository;
  @Autowired
  private FlightRepository flightRepository;
  @Autowired
  private HarvestReportRepository harvestReportRepository;
  @Autowired
  private JdbcTemplate jdbcTemplate;
  @Autowired
  private OtherReportRepository otherReportRepository;
  @Autowired
  private ReportService reportService;
  @Autowired
  private SimplifiedCombatReportRepository simplifiedCombatReportRepository;
  @Autowired
  private TransportReportRepository transportReportRepository;
  @Autowired
  private UserRepository userRepository;

  private long alice;
  private long home;
  private long bob;
  private long target;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice");
    home = fixtures.moon(alice, 1, 1, 1, body -> {
      body.setResources(new Resources(10000, 10000, 10000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 5, UnitKind.COLONY_SHIP, 2, UnitKind.RECYCLER, 3,
          UnitKind.ESPIONAGE_PROBE, 7));
    });
    bob = fixtures.user("bob");
    target = fixtures.moon(bob, 1, 1, 2, body -> body.setResources(new Resources(4000, 2000, 1000)));
  }

  @Test
  public void transport_sentFromThePage() {
    assertThat(mvc.post().uri("/flights/send").param("body", "" + home).param("mission", "TRANSPORT")
        .param("galaxy", "1").param("system", "1").param("position", "2").param("kind", "MOON").param("factor", "10")
        .param("units[SMALL_CARGO]", "2").param("metal", "3000").param("crystal", "200").param("deuterium", "10")
        .with(fixtures.signedIn(alice)).with(csrf()))
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/flights?body=" + home);
    // The fuel: 1 + 2 * 10 * 1005 / 35000 * (1 + 1)^2, rounded.
    assertResources(body(home), 7000, 9800, 9987);
    assertThat(body(home).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(3);
    var flight = flights.only();
    assertThat(between(flight.getDepartureAt(), flight.getArrivalAt())).isEqualTo(SMALL_CARGO_DURATION);
    assertThat(between(flight.getArrivalAt(), flight.getReturnAt())).isEqualTo(SMALL_CARGO_DURATION);
    assertThat(mvc.get().uri("/flights").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("name=\"flight\" type=\"hidden\" value=\"" + flight.getId() + "\"");

    assertThat(events.runNext()).isEqualTo(flight.getArrivalAt());

    assertResources(body(target), 7000, 2200, 1010);
    assertResources(flights.only().getResources(), 0, 0, 0);
    assertThat(transportReportRepository.findAll())
        .extracting(TransportReport::getKind, TransportReport::getPartnerName)
        .containsExactlyInAnyOrder(tuple(TransportKind.OUTGOING, "bob"), tuple(TransportKind.INCOMING, "alice"));
    assertThat(mvc.get().uri("/reports/transport").param("body", "" + target).with(fixtures.signedIn(bob)))
        .hasStatusOk()
        .bodyText().contains("alice");

    assertThat(events.runNext()).isEqualTo(flight.getReturnAt());

    assertBackHome(UnitKind.SMALL_CARGO, 5);
    assertResources(body(home), 7000, 9800, 9987);
    assertThat(otherReportRepository.findAll()).extracting(OtherReport::getKind)
        .containsExactly(OtherReportKind.RETURN);
    assertThat(mvc.get().uri("/reports/other").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk();
  }

  @Test
  public void transport_betweenOwnBodies() {
    fixtures.moon(alice, 1, 1, 3);
    send(MissionDto.TRANSPORT, 3, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 2), 100);

    events.runNext();

    assertThat(transportReportRepository.findAll())
        .extracting(TransportReport::getKind, TransportReport::getPartnerName)
        .containsExactly(tuple(TransportKind.OWN, "alice"));
  }

  // The planet produces until the fleet arrives, and is shown as active then.
  @Test
  public void arrival_bringsThePlanetForward() {
    var colony = fixtures.planet(alice, 1, 1, 2);
    var from = body(colony).getUpdatedAt();
    var total = 0;
    for (var mission : List.of(MissionDto.TRANSPORT, MissionDto.DEPLOYMENT)) {
      send(mission, 2, CoordinatesKindDto.PLANET, Map.of(UnitKindDto.SMALL_CARGO, 1), 1000);
      total += 1000;

      var arrivalAt = events.runNext();

      var planet = body(colony);
      assertThat(planet.getUpdatedAt()).isEqualTo(arrivalAt);
      // 20 an hour.
      assertThat(planet.getResources().getMetal())
          .isCloseTo(total + 20 * between(from, arrivalAt).toSeconds() / 3600.0, within(0.01));
      assertThat(activityService.getBodyActivity(colony)).isEqualTo(arrivalAt.toInstant().getEpochSecond());
      if (mission == MissionDto.TRANSPORT) {
        events.runNext();
      }
    }
  }

  @Test
  public void return_bringsThePlanetForward() {
    var planet = fixtures.planet(alice, 1, 1, 3, body -> {
      body.setResources(new Resources(0, 0, 10));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 1));
    });
    var departureAt = flights.send(planet, MissionDto.TRANSPORT, moonAt(1, 1, 2), Map.of(UnitKindDto.SMALL_CARGO, 1))
        .getDepartureAt();
    var metal = body(planet).getResources().getMetal();

    // A transport shows both sides as active when it arrives.
    var arrivalAt = events.runNext();
    assertThat(activityService.getBodyActivity(planet)).isEqualTo(arrivalAt.toInstant().getEpochSecond());

    var returnAt = events.runNext();

    assertThat(body(planet).getUpdatedAt()).isEqualTo(returnAt);
    assertThat(body(planet).getResources().getMetal())
        .isCloseTo(metal + 20 * between(departureAt, returnAt).toSeconds() / 3600.0, within(0.01));
    assertThat(activityService.getBodyActivity(planet)).isEqualTo(returnAt.toInstant().getEpochSecond());
  }

  @Test
  public void deployment_stays() {
    var colony = fixtures.moon(alice, 1, 1, 3);
    send(MissionDto.DEPLOYMENT, 3, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 2), 100);

    events.runNext();

    assertThat(body(colony).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(2);
    assertResources(body(colony), 100, 0, 0);
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
    assertThat(otherReportRepository.findAll()).extracting(OtherReport::getKind)
        .containsExactly(OtherReportKind.DEPLOYMENT);
  }

  @Test
  public void colonization_usesUpOneShip() {
    send(MissionDto.COLONIZATION, 4, CoordinatesKindDto.PLANET, Map.of(UnitKindDto.COLONY_SHIP, 2), 100);

    var arrivalAt = events.runNext();

    var colony = bodyRepository.findByCoordinates(new Coordinates(1, 1, 4, CoordinatesKind.PLANET)).orElseThrow();
    assertThat(colony.getCreatedAt()).isEqualTo(arrivalAt);
    // A colony starts with 1000 metal and 500 crystal.
    assertResources(colony, 1100, 500, 0);
    assertThat(otherReportRepository.findAll()).extracting(OtherReport::getKind, OtherReport::getParam)
        .containsExactly(tuple(OtherReportKind.COLONIZATION, (double) colony.getDiameter()));

    events.runNext();

    assertBackHome(UnitKind.COLONY_SHIP, 1);
    assertThat(body(home).getResources().getMetal()).isEqualTo(9900);
  }

  @Test
  public void colonization_limitedByAstrophysics() {
    fixtures.planet(alice, 1, 1, 1);
    assertThat(colonize(4)).isFalse();
    assertThat(otherReportRepository.findAll()).extracting(OtherReport::getKind, OtherReport::getParam)
        .containsExactly(tuple(OtherReportKind.COLONIZATION, null), tuple(OtherReportKind.RETURN, null));

    // A second planet at level 1, and a third one at level 3.
    technologies(alice, Map.of(TechnologyKind.ASTROPHYSICS, 1));
    assertThat(colonize(4)).isTrue();
    technologies(alice, Map.of(TechnologyKind.ASTROPHYSICS, 2));
    assertThat(colonize(5)).isFalse();
    technologies(alice, Map.of(TechnologyKind.ASTROPHYSICS, 3));
    assertThat(colonize(5)).isTrue();
  }

  @Test
  public void colonization_ofATakenPlace() {
    send(MissionDto.COLONIZATION, 4, CoordinatesKindDto.PLANET, Map.of(UnitKindDto.COLONY_SHIP, 1), 100);
    var bobsColony = fixtures.planet(bob, 1, 1, 4);

    events.runNext();

    assertThat(body(bobsColony).getUser().getId()).isEqualTo(bob);
    assertResources(body(bobsColony), 0, 0, 0);

    events.runNext();

    assertBackHome(UnitKind.COLONY_SHIP, 2);
    assertThat(body(home).getResources().getMetal()).isEqualTo(10000);
  }

  @Test
  public void harvest_fillsTheRecyclers() {
    fixtures.inTransaction(() -> debrisFieldRepository.save(
        new DebrisField(new DebrisFieldKey(1, 1, 2), Fixtures.now(), Fixtures.now(), 100000, 1000)));
    send(MissionDto.HARVEST, 2, CoordinatesKindDto.DEBRIS_FIELD, Map.of(UnitKindDto.RECYCLER, 3), 0);
    var stock = body(home).getResources();

    events.runNext();

    // The whole crystal, and metal for the rest of 3 * 20000.
    var debris = debrisFieldRepository.findById(new DebrisFieldKey(1, 1, 2)).orElseThrow();
    assertThat(debris.getMetal()).isEqualTo(41000);
    assertThat(debris.getCrystal()).isZero();
    assertThat(harvestReportRepository.count()).isEqualTo(1);

    events.runNext();

    assertBackHome(UnitKind.RECYCLER, 3);
    assertResources(body(home), stock.getMetal() + 59000, stock.getCrystal() + 1000, stock.getDeuterium());
  }

  // Half of the room is for each, unless there is too little of one.
  @Test
  public void harvest_sharesTheRoom() {
    // The metal on board takes room from the recyclers, unless another ship has enough.
    assertHarvest(Map.of(UnitKindDto.RECYCLER, 2), 1000, 100000, 100000, 19500, 19500);
    assertHarvest(Map.of(UnitKindDto.RECYCLER, 2, UnitKindDto.SMALL_CARGO, 1), 1000, 100000, 100000, 20000, 20000);
    assertHarvest(Map.of(UnitKindDto.RECYCLER, 2), 1000, 300, 100000, 300, 38700);
    assertHarvest(Map.of(UnitKindDto.RECYCLER, 2), 1000, 300, 200, 300, 200);
    // The odd unit is metal.
    assertHarvest(Map.of(UnitKindDto.RECYCLER, 2), 1001, 100000, 100000, 19500, 19499);
  }

  @Test
  public void hold_staysForItsTime() {
    fixtures.rankEqually(alice, bob);
    send(MissionDto.HOLD, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 1), 0);

    var arrivalAt = events.runNext();
    var holdUntil = events.runNext();
    var returnAt = events.runNext();

    assertThat(between(arrivalAt, holdUntil)).isEqualTo(Duration.ofHours(1));
    assertThat(between(holdUntil, returnAt)).isEqualTo(SMALL_CARGO_DURATION);
    assertBackHome(UnitKind.SMALL_CARGO, 5);
  }

  @Test
  public void hold_canTurnBackAtOnce() {
    fixtures.rankEqually(alice, bob);
    assertThat(mvc.post().uri("/flights/send").param("body", "" + home).param("mission", "HOLD").param("holdTime", "0")
        .param("galaxy", "1").param("system", "1").param("position", "2").param("kind", "MOON").param("factor", "10")
        .param("units[SMALL_CARGO]", "1").with(fixtures.signedIn(alice)).with(csrf()))
        .hasRedirectedUrl("/flights?body=" + home);

    var arrivalAt = events.runNext();

    assertThat(between(arrivalAt, events.runNext())).isEqualTo(SMALL_CARGO_DURATION);
    assertBackHome(UnitKind.SMALL_CARGO, 5);
  }

  @Test
  public void espionage_reportsToBothSides() {
    fixtures.rankEqually(alice, bob);
    send(MissionDto.ESPIONAGE, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.ESPIONAGE_PROBE, 7), 0);

    events.runNext();

    // No ships on the moon, so nothing counters the probes.
    assertThat(simplifiedCombatReportRepository.count()).isZero();
    assertThat(espionageReportRepository.findAll()).singleElement().satisfies(report -> {
      assertThat(report.getEnemyName()).isEqualTo("bob");
      assertResources(report.getResources(), 4000, 2000, 1000);
    });
    assertThat(otherReportRepository.findAll()).extracting(OtherReport::getKind, report -> report.getUser().getId())
        .containsExactly(tuple(OtherReportKind.HOSTILE_ESPIONAGE, bob));
    assertThat(mvc.get().uri("/reports/espionage").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("bob");

    events.runNext();

    assertBackHome(UnitKind.ESPIONAGE_PROBE, 7);
    // The return of probes is not worth a report.
    assertThat(otherReportRepository.count()).isEqualTo(1);
  }

  // The difference of the levels counts squared.
  @Test
  public void espionage_moreProbesSeeMore() {
    fixtures.rankEqually(alice, bob);
    fixtures.inTransaction(() -> {
      body(home).setUnitsCount(UnitKind.ESPIONAGE_PROBE, 20);
      body(target).setUnitsCount(UnitKind.ROCKET_LAUNCHER, 3);
    });
    technologies(bob, Map.of(TechnologyKind.ESPIONAGE_TECHNOLOGY, 3));
    technologies(alice, Map.of(TechnologyKind.ESPIONAGE_TECHNOLOGY, 1));
    assertThat(IntStream.of(5, 6, 7, 8, 9, 10, 11).mapToObj(this::seenBy))
        .containsExactly("", "F", "FD", "FD", "FDB", "FDB", "FDBT");

    technologies(alice, Map.of(TechnologyKind.ESPIONAGE_TECHNOLOGY, 5));
    assertThat(IntStream.of(1, 2, 3).mapToObj(this::seenBy)).containsExactly("FDB", "FDB", "FDBT");
  }

  // Ships see the probes, those of a holding fleet too.
  @Test
  public void espionage_seesHoldingFleets() {
    var carol = fixtures.user("carol", user -> user.setTechnologies(Map.of(TechnologyKind.COMPUTER_TECHNOLOGY, 1)));
    var carolsHome = fixtures.moon(carol, 1, 1, 3, body -> {
      body.setResources(new Resources(0, 0, 1000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 1));
    });
    fixtures.rankEqually(alice, bob, carol);
    technologies(alice, Map.of(TechnologyKind.ESPIONAGE_TECHNOLOGY, 2));
    fixtures.inTransaction(() -> {
      var body = body(target);
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 1, UnitKind.ROCKET_LAUNCHER, 3));
      body.setBuildings(Map.of(BuildingKind.LUNAR_BASE, 2));
    });
    flights.send(carolsHome, MissionDto.HOLD, moonAt(1, 1, 2), Map.of(UnitKindDto.SMALL_CARGO, 1));
    var probes = send(MissionDto.ESPIONAGE, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.ESPIONAGE_PROBE, 6), 0);
    // The probes would be there long before carol.
    jdbcTemplate.update("update flights set arrival_at = arrival_at + interval '2 hours'," +
        " return_at = return_at + interval '2 hours' where id = ?", probes.getId());
    jdbcTemplate.update("update events set at = at + interval '2 hours' where param = ?", probes.getId());
    var arrivalAt = flights.get(probes.getId()).getArrivalAt().toInstant();
    activityService.handleBodyActivity(target, arrivalAt.minusSeconds(20 * 60).getEpochSecond());
    // carol's arrival, which is no activity on the moon.
    events.runNext();

    events.runNext();

    var stored = espionageReportRepository.findAll().getFirst();
    var token = Base64.getUrlEncoder().encodeToString(stored.getToken());
    var report = reportService.getEspionageReport(stored.getId(), token);
    assertThat(report.getFleet()).containsOnly(Map.entry(UnitKindDto.SMALL_CARGO, 2));
    assertThat(report.getDefense()).containsOnly(Map.entry(UnitKindDto.ROCKET_LAUNCHER, 3));
    assertThat(report.getBuildings()).isEqualTo(Map.of(BuildingKindDto.LUNAR_BASE, 2));
    assertThat(report.getActivity()).isEqualTo(20);
    // 0.25 % for each probe and ship, halved by each level alice is ahead.
    assertThat(report.getCounterChance()).isCloseTo(0.0075, within(1e-6));
    assertThat(stored.getFleet()).isEqualTo(8000);
    assertThat(stored.getDefense()).isEqualTo(6000);
    assertThat(activityService.getBodyActivity(target)).isEqualTo(arrivalAt.getEpochSecond());
    assertThat(mvc.get().uri("/espionage-report").param("id", "" + stored.getId()).param("token", token))
        .hasStatusOk()
        .bodyText().contains("bob");
  }

  @Test
  public void espionage_probesAreShotDown() {
    fixtures.rankEqually(alice, bob);
    fixtures.inTransaction(() -> body(target).setUnitsCount(UnitKind.SMALL_CARGO, 400));
    send(MissionDto.ESPIONAGE, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.ESPIONAGE_PROBE, 1), 0);

    events.runNext();

    // The chance is 100 %. The report arrives all the same.
    assertThat(espionageReportRepository.findAll()).singleElement()
        .satisfies(report -> assertThat(report.getCounterChance()).isEqualTo(1));
    assertThat(simplifiedCombatReportRepository.findAll()).extracting(report -> report.getResult())
        .containsExactlyInAnyOrder(CombatResult.WIN, CombatResult.LOSS);
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
  }

  // Other ships are always seen.
  @Test
  public void espionage_withAnEscort() {
    fixtures.rankEqually(alice, bob);
    fixtures.inTransaction(() -> body(target).setUnitsCount(UnitKind.PLASMA_TURRET, 100));
    send(MissionDto.ESPIONAGE, 2, CoordinatesKindDto.MOON,
        Map.of(UnitKindDto.ESPIONAGE_PROBE, 1, UnitKindDto.SMALL_CARGO, 1), 0);

    events.runNext();

    assertThat(otherReportRepository.findAll()).extracting(OtherReport::getKind, OtherReport::getParam)
        .containsExactly(tuple(OtherReportKind.HOSTILE_ESPIONAGE, 1.0));
    assertThat(simplifiedCombatReportRepository.count()).isEqualTo(2);
    assertThat(flightRepository.count()).isZero();
  }

  @Test
  public void attack_plundersAnUndefendedBody() {
    fixtures.rankEqually(alice, bob);
    send(MissionDto.ATTACK, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 5), 0);
    var stock = body(home).getResources();

    var arrivalAt = events.runNext();

    assertResources(body(target), 2000, 1000, 500);
    assertThat(body(target).getUpdatedAt()).isEqualTo(arrivalAt);
    assertThat(activityService.getBodyActivity(target)).isEqualTo(arrivalAt.toInstant().getEpochSecond());
    var reports = simplifiedCombatReportRepository.findAll();
    assertThat(reports).extracting(report -> report.getEnemyName(), report -> report.getResult())
        .containsExactlyInAnyOrder(tuple("bob", CombatResult.WIN), tuple("alice", CombatResult.LOSS));
    assertThat(mvc.get().uri("/combat-report").param("id", "" + reports.getFirst().getCombatReportId()))
        .hasStatusOk()
        .bodyText().contains("alice", "bob");

    events.runNext();

    assertBackHome(UnitKind.SMALL_CARGO, 5);
    assertResources(body(home), stock.getMetal() + 2000, stock.getCrystal() + 1000, stock.getDeuterium() + 500);
  }

  @Test
  public void recall_fliesBackAsLongAsItFlew() {
    send(MissionDto.TRANSPORT, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 2), 100);
    jdbcTemplate.update("update flights set departure_at = departure_at - interval '1 hour'");

    assertThat(mvc.post().uri("/flights/recall").param("body", "" + home).param("flight", "" + flights.only().getId())
        .with(fixtures.signedIn(alice)).with(csrf()))
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/flights?body=" + home);

    // The recall takes the real time.
    assertThat(between(flights.only().getDepartureAt(), flights.only().getReturnAt()))
        .isBetween(Duration.ofSeconds(7200), Duration.ofSeconds(7220));

    events.runNext();

    assertBackHome(UnitKind.SMALL_CARGO, 5);
    assertThat(body(home).getResources().getMetal()).isEqualTo(10000);
    assertResources(body(target), 4000, 2000, 1000);
  }

  // The fleet flies back as long as it came, and leaves at once.
  @Test
  public void recall_ofAHoldingFleet() {
    fixtures.rankEqually(alice, bob);
    var flight = send(MissionDto.HOLD, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 1), 0);
    events.runNext();
    flights.letPass(SMALL_CARGO_DURATION.plusMinutes(10));
    assertThat(mvc.get().uri("/flights").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("action=\"/flights/recall\"");

    assertThat(recall(alice, home, flight.getId())).hasRedirectedUrl("/flights?body=" + home);

    var recalled = flights.only();
    assertThat(between(recalled.getArrivalAt(), recalled.getHoldUntil()))
        .isBetween(Duration.ofMinutes(10), Duration.ofMinutes(10).plusSeconds(20));
    assertThat(between(recalled.getHoldUntil(), recalled.getReturnAt())).isEqualTo(SMALL_CARGO_DURATION);
    assertNotRecalled(recall(alice, home, flight.getId()), home, "UNRECALLABLE_FLIGHT");
    // Instead of the end of the hold.
    assertThat(events.runNext()).isEqualTo(recalled.getReturnAt());
    assertBackHome(UnitKind.SMALL_CARGO, 5);
  }

  @Test
  public void recall_ofAHoldOnItsWay() {
    fixtures.rankEqually(alice, bob);
    var flight = send(MissionDto.HOLD, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 1), 0);
    flights.letPass(Duration.ofHours(1));

    recall(alice, home, flight.getId());

    assertThat(flights.only().getArrivalAt()).isNull();
    assertThat(between(flights.only().getDepartureAt(), flights.only().getReturnAt()))
        .isBetween(Duration.ofSeconds(7200), Duration.ofSeconds(7220));
    events.runNext();
    assertBackHome(UnitKind.SMALL_CARGO, 5);
  }

  @Test
  public void recall_refused() {
    var flight = send(MissionDto.TRANSPORT, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 2), 100)
        .getId();
    assertNotRecalled(recall(bob, target, flight), target, "UNAUTHORIZED_FLIGHT_ACCESS");
    assertNotRecalled(recall(alice, home, flight + 1), home, "FLIGHT_DOES_NOT_EXIST");
    assertNotRecalled(flights.loseRace("flights", flight, () -> recall(alice, home, flight)), home, "CONCURRENCY");
    assertThat(flights.only().getArrivalAt()).isNotNull();

    // On its way back.
    var arrivalAt = events.runNext();
    flights.letPass(SMALL_CARGO_DURATION.plusMinutes(10));
    assertNotRecalled(recall(alice, home, flight), home, "UNRECALLABLE_FLIGHT");
    assertThat(mvc.get().uri("/flights").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("Transport").doesNotContain("action=\"/flights/recall\"");
    assertThat(between(flights.only().getArrivalAt(), arrivalAt)).isEqualTo(SMALL_CARGO_DURATION.plusMinutes(10));
    assertThat(eventRepository.count()).isEqualTo(1);
  }

  @Test
  public void recall_onlyOnce() {
    var flight = send(MissionDto.TRANSPORT, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 2), 100)
        .getId();
    flights.letPass(Duration.ofHours(1));
    recall(alice, home, flight);

    assertNotRecalled(recall(alice, home, flight), home, "UNRECALLABLE_FLIGHT");

    assertThat(eventRepository.count()).isEqualTo(1);
  }

  @Test
  public void errors_haveAMessage() {
    for (var error : FlightErrorDto.values()) {
      assertThat(mvc.get().uri("/flights").param("body", "" + home).param("error", "" + error)
          .with(fixtures.signedIn(alice))).as("" + error)
          .hasStatusOk()
          .bodyText().contains("<td class=\"error\">").doesNotContain("??");
    }
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  // From home to 1:1, at full speed, with an hour to hold.
  private Flight send(MissionDto mission, int position, CoordinatesKindDto kind, Map<UnitKindDto, Integer> units,
                      double metal) {
    return flights.send(home, mission, new CoordinatesDto(1, 1, position, kind), units, 10,
        new ResourcesDto(metal, 0, 0), null);
  }

  private MvcTestResult recall(long user, long body, long flight) {
    return mvc.post().uri("/flights/recall").param("body", "" + body).param("flight", "" + flight)
        .with(fixtures.signedIn(user)).with(csrf()).exchange();
  }

  private void assertNotRecalled(MvcTestResult result, long body, String error) {
    assertThat(result).hasRedirectedUrl("/flights?body=" + body + "&error=" + error);
  }

  private void technologies(long user, Map<TechnologyKind, Integer> technologies) {
    fixtures.inTransaction(() -> userRepository.findById(user).orElseThrow().setTechnologies(technologies));
  }

  // One colony ship to 1:1, with 100 metal on board. Returns whether it has settled.
  private boolean colonize(int position) {
    var planets = bodyRepository.count();
    send(MissionDto.COLONIZATION, position, CoordinatesKindDto.PLANET, Map.of(UnitKindDto.COLONY_SHIP, 1), 100);
    events.runNext();
    var settled = bodyRepository.count() > planets;
    if (settled) {
      // The ship is used up.
      assertThat(flightRepository.count()).isZero();
      assertThat(eventRepository.count()).isZero();
    } else {
      // It returns with everything.
      assertResources(flights.only().getResources(), 100, 0, 0);
      assertThat(flights.only().getUnitsCount(UnitKind.COLONY_SHIP)).isEqualTo(1);
      events.runNext();
    }
    return settled;
  }

  // The fleet leaves with the cargo, in metal, for a debris field of so much metal and crystal.
  private void assertHarvest(Map<UnitKindDto, Integer> units, long cargo, long metal, long crystal,
                             long harvestedMetal, long harvestedCrystal) {
    fixtures.inTransaction(() -> debrisFieldRepository.save(
        new DebrisField(new DebrisFieldKey(1, 1, 2), Fixtures.now(), Fixtures.now(), metal, crystal)));
    harvestReportRepository.deleteAll();
    send(MissionDto.HARVEST, 2, CoordinatesKindDto.DEBRIS_FIELD, units, cargo);

    var arrivalAt = events.runNext();

    assertResources(flights.only().getResources(), cargo + harvestedMetal, harvestedCrystal, 0);
    var debris = debrisFieldRepository.findById(new DebrisFieldKey(1, 1, 2)).orElseThrow();
    assertThat(debris).extracting(DebrisField::getMetal, DebrisField::getCrystal, DebrisField::getUpdatedAt)
        .containsExactly(metal - harvestedMetal, crystal - harvestedCrystal, arrivalAt);
    assertThat(harvestReportRepository.findAll()).singleElement()
        .extracting(HarvestReport::getNumRecyclers, HarvestReport::getHarvestedMetal,
            HarvestReport::getHarvestedCrystal, HarvestReport::getRemainingMetal, HarvestReport::getRemainingCrystal)
        .containsExactly(2, harvestedMetal, harvestedCrystal, metal - harvestedMetal, crystal - harvestedCrystal);
    events.runNext();
  }

  // The parts of the report that so many probes bring, one letter each.
  private String seenBy(int probes) {
    espionageReportRepository.deleteAll();
    send(MissionDto.ESPIONAGE, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.ESPIONAGE_PROBE, probes), 0);
    events.runNext();
    events.runNext();
    var stored = espionageReportRepository.findAll().getFirst();
    var report = reportService.getEspionageReport(stored.getId(),
        Base64.getUrlEncoder().encodeToString(stored.getToken()));
    return (report.getFleet() != null ? "F" : "") + (report.getDefense() != null ? "D" : "") +
        (report.getBuildings() != null ? "B" : "") + (report.getTechnologies() != null ? "T" : "");
  }

  private void assertBackHome(UnitKind kind, int count) {
    assertThat(body(home).getUnitsCount(kind)).isEqualTo(count);
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
  }
}
