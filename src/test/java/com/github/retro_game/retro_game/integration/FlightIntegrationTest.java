package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.CoordinatesDto;
import com.github.retro_game.retro_game.dto.CoordinatesKindDto;
import com.github.retro_game.retro_game.dto.FlightErrorDto;
import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.ResourcesDto;
import com.github.retro_game.retro_game.dto.SendFleetParamsDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.CombatResult;
import com.github.retro_game.retro_game.entity.Coordinates;
import com.github.retro_game.retro_game.entity.CoordinatesKind;
import com.github.retro_game.retro_game.entity.DebrisField;
import com.github.retro_game.retro_game.entity.DebrisFieldKey;
import com.github.retro_game.retro_game.entity.Flight;
import com.github.retro_game.retro_game.entity.OtherReport;
import com.github.retro_game.retro_game.entity.OtherReportKind;
import com.github.retro_game.retro_game.entity.Resources;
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
import com.github.retro_game.retro_game.service.FlightService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.Date;
import java.util.EnumMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// Missions from sending the fleet to its return. The fleets fly between moons, which produce nothing, so the
// resources are exact.
public class FlightIntegrationTest extends IntegrationTest {
  // Distance 1005 at speed 5000: 35000 / 10 * sqrt(10 * 1005 / 5000) + 10.
  private static final Duration SMALL_CARGO_DURATION = Duration.ofSeconds(4972);

  @Autowired
  private FlightService flightService;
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
  private SimplifiedCombatReportRepository simplifiedCombatReportRepository;
  @Autowired
  private TransportReportRepository transportReportRepository;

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
    var flight = flight();
    assertThat(between(flight.getDepartureAt(), flight.getArrivalAt())).isEqualTo(SMALL_CARGO_DURATION);
    assertThat(between(flight.getArrivalAt(), flight.getReturnAt())).isEqualTo(SMALL_CARGO_DURATION);
    assertThat(mvc.get().uri("/flights").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("name=\"flight\" type=\"hidden\" value=\"" + flight.getId() + "\"");

    assertThat(events.runNext()).isEqualTo(flight.getArrivalAt());

    assertResources(body(target), 7000, 2200, 1010);
    assertResources(flight().getResources(), 0, 0, 0);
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
  public void send_refused() {
    assertThat(mvc.post().uri("/flights/send").param("body", "" + home).param("mission", "TRANSPORT")
        .param("galaxy", "1").param("system", "1").param("position", "3").param("kind", "MOON").param("factor", "10")
        .param("units[SMALL_CARGO]", "2")
        .with(fixtures.signedIn(alice)).with(csrf()))
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/flights/send?body=" + home + "&error=BODY_DOES_NOT_EXIST");

    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
    assertThat(body(home).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(5);
    assertResources(body(home), 10000, 10000, 10000);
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
    assertThat(otherReportRepository.findAll()).extracting(OtherReport::getKind)
        .containsExactly(OtherReportKind.HOSTILE_ESPIONAGE);
    assertThat(mvc.get().uri("/reports/espionage").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("bob");

    events.runNext();

    assertBackHome(UnitKind.ESPIONAGE_PROBE, 7);
  }

  @Test
  public void attack_plundersAnUndefendedBody() {
    fixtures.rankEqually(alice, bob);
    send(MissionDto.ATTACK, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 5), 0);
    var stock = body(home).getResources();

    events.runNext();

    assertResources(body(target), 2000, 1000, 500);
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
  public void attack_noobProtection() {
    // Without a ranking everyone is a noob.
    assertThat(mvc.post().uri("/flights/send").param("body", "" + home).param("mission", "ATTACK")
        .param("galaxy", "1").param("system", "1").param("position", "2").param("kind", "MOON").param("factor", "10")
        .param("units[SMALL_CARGO]", "2")
        .with(fixtures.signedIn(alice)).with(csrf()))
        .hasRedirectedUrl("/flights/send?body=" + home + "&error=NOOB_PROTECTION");
  }

  @Test
  public void recall_fliesBackAsLongAsItFlew() {
    send(MissionDto.TRANSPORT, 2, CoordinatesKindDto.MOON, Map.of(UnitKindDto.SMALL_CARGO, 2), 100);
    jdbcTemplate.update("update flights set departure_at = departure_at - interval '1 hour'");

    assertThat(mvc.post().uri("/flights/recall").param("body", "" + home).param("flight", "" + flight().getId())
        .with(fixtures.signedIn(alice)).with(csrf()))
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/flights?body=" + home);

    // The recall takes the real time.
    assertThat(between(flight().getDepartureAt(), flight().getReturnAt()))
        .isBetween(Duration.ofSeconds(7200), Duration.ofSeconds(7220));

    events.runNext();

    assertBackHome(UnitKind.SMALL_CARGO, 5);
    assertThat(body(home).getResources().getMetal()).isEqualTo(10000);
    assertResources(body(target), 4000, 2000, 1000);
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

  // From home to 1:1, at full speed, with an hour to hold.
  private void send(MissionDto mission, int position, CoordinatesKindDto kind, Map<UnitKindDto, Integer> units,
                    double metal) {
    fixtures.actAs(alice);
    flightService.send(new SendFleetParamsDto(home, new EnumMap<>(units), mission, 1,
        new CoordinatesDto(1, 1, position, kind), 10, new ResourcesDto(metal, 0, 0), null));
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  // The only flight.
  private Flight flight() {
    assertThat(flightRepository.count()).isEqualTo(1);
    return flightRepository.findAll().getFirst();
  }

  private void assertBackHome(UnitKind kind, int count) {
    assertThat(body(home).getUnitsCount(kind)).isEqualTo(count);
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
  }

  private static void assertResources(Body body, double metal, double crystal, double deuterium) {
    assertResources(body.getResources(), metal, crystal, deuterium);
  }

  private static void assertResources(Resources resources, double metal, double crystal, double deuterium) {
    assertThat(resources).usingRecursiveComparison().isEqualTo(new Resources(metal, crystal, deuterium));
  }

  private static Duration between(Date from, Date to) {
    return Duration.between(from.toInstant(), to.toInstant());
  }
}
