package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.Mission;
import com.github.retro_game.retro_game.entity.OtherReport;
import com.github.retro_game.retro_game.entity.OtherReportKind;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.EventRepository;
import com.github.retro_game.retro_game.repository.FlightRepository;
import com.github.retro_game.retro_game.repository.OtherReportRepository;
import com.github.retro_game.retro_game.repository.UserRepository;
import com.github.retro_game.retro_game.service.ActivityService;
import com.github.retro_game.retro_game.service.FlightService;
import com.github.retro_game.retro_game.service.exception.WrongMainTargetException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Duration;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.github.retro_game.retro_game.integration.Flights.between;
import static com.github.retro_game.retro_game.integration.Flights.planetAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// alice fires at bob's planet, four systems away. A missile has 12000 weapons, and a unit of defense takes a tenth of
// its armor: 200 for a rocket launcher or a light laser, and 800 for a heavy laser.
public class MissileIntegrationTest extends IntegrationTest {
  @Autowired
  private ActivityService activityService;
  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private EventRepository eventRepository;
  @Autowired
  private FlightRepository flightRepository;
  @Autowired
  private FlightService flightService;
  @Autowired
  private OtherReportRepository otherReportRepository;
  @Autowired
  private UserRepository userRepository;

  private long alice;
  private long home;
  private long bob;
  private long target;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice", user -> user.setTechnologies(Map.of(TechnologyKind.IMPULSE_DRIVE, 1)));
    home = fixtures.planet(alice, 1, 1, 1, body -> {
      body.setResources(new Resources(1e6, 1e6, 1e6));
      body.setUnits(Map.of(UnitKind.INTERPLANETARY_MISSILE, 5, UnitKind.SMALL_CARGO, 1));
    });
    bob = fixtures.user("bob");
    target = fixtures.planet(bob, 1, 5, 2);
    fixtures.rankEqually(alice, bob);
  }

  @Test
  public void send_fromThePage() {
    defense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 100));
    assertThat(mvc.get().uri("/flights/send-missiles").param("body", "" + home).param("galaxy", "1")
        .param("system", "5").param("position", "2").param("kind", "PLANET").with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText()
        .contains("(<span>5</span>)", "value=\"ROCKET_LAUNCHER\"", "name=\"system\" type=\"number\" value=\"5\"")
        .doesNotContain("value=\"ANTI_BALLISTIC_MISSILE\"", "value=\"INTERPLANETARY_MISSILE\"");

    assertThat(post("numMissiles", "1")).hasRedirectedUrl("/flights?body=" + home);

    var flight = flights.only();
    assertThat(flight.getMission()).isEqualTo(Mission.MISSILE_ATTACK);
    assertThat(body(home).getUnitsCount(UnitKind.INTERPLANETARY_MISSILE)).isEqualTo(4);
    // 30 seconds, and a minute for each system.
    assertThat(between(flight.getDepartureAt(), flight.getArrivalAt())).isEqualTo(Duration.ofSeconds(270));
    assertThat(mvc.get().uri("/flights").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("Missile attack").doesNotContain("action=\"/flights/recall\"");
    assertThat(mvc.post().uri("/flights/recall").param("body", "" + home).param("flight", "" + flight.getId())
        .with(fixtures.signedIn(alice)).with(csrf()))
        .hasRedirectedUrl("/flights?body=" + home + "&error=UNRECALLABLE_FLIGHT");

    assertThat(events.runNext()).isEqualTo(flight.getArrivalAt());

    assertDefense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 40));
    assertReport(60);
    assertThat(mvc.get().uri("/reports/other").param("body", "" + target).with(fixtures.signedIn(bob)))
        .hasStatusOk()
        .bodyText().contains("60");
    // Missiles don't return.
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
  }

  // The first system is next to the last one.
  @Test
  public void send_aroundTheEdge() {
    fixtures.planet(bob, 1, 498, 2);

    assertThat(post("system", "498", "numMissiles", "1")).hasRedirectedUrl("/flights?body=" + home);

    var flight = flights.only();
    assertThat(between(flight.getDepartureAt(), flight.getArrivalAt())).isEqualTo(Duration.ofSeconds(210));
  }

  // Whatever power is left hits the other units in their order.
  @Test
  public void attack_mainTargetFirst() {
    defense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 5, UnitKind.LIGHT_LASER, 100, UnitKind.HEAVY_LASER, 10,
        UnitKind.ANTI_BALLISTIC_MISSILE, 2, UnitKind.INTERPLANETARY_MISSILE, 3, UnitKind.SMALL_CARGO, 7));

    fire("numMissiles", "3", "mainTarget", "HEAVY_LASER");

    // One gets through: 10 * 800, 5 * 200 and 15 * 200.
    assertDefense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 0, UnitKind.LIGHT_LASER, 85, UnitKind.HEAVY_LASER, 0,
        UnitKind.ANTI_BALLISTIC_MISSILE, 0, UnitKind.INTERPLANETARY_MISSILE, 3, UnitKind.SMALL_CARGO, 7));
    assertReport(30);
  }

  @Test
  public void attack_withoutTheMainTarget() {
    defense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 100));

    fire("numMissiles", "1", "mainTarget", "PLASMA_TURRET");

    assertDefense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 40));
    assertReport(60);
  }

  // The target's own missiles are safe in their silo.
  @Test
  public void attack_withPowerToSpare() {
    defense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 5, UnitKind.INTERPLANETARY_MISSILE, 3));

    fire("numMissiles", "1");

    assertDefense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 0, UnitKind.INTERPLANETARY_MISSILE, 3));
    assertReport(5);
  }

  @Test
  public void attack_allShotDown() {
    defense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 100, UnitKind.ANTI_BALLISTIC_MISSILE, 5));

    fire("numMissiles", "2");

    assertDefense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 100, UnitKind.ANTI_BALLISTIC_MISSILE, 3));
    assertReport(0);
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
  }

  @Test
  public void attack_countsTheTechnologies() {
    defense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 100));
    technologies(alice, Map.of(TechnologyKind.IMPULSE_DRIVE, 1, TechnologyKind.WEAPONS_TECHNOLOGY, 5));
    technologies(bob, Map.of(TechnologyKind.ARMOR_TECHNOLOGY, 10));

    fire("numMissiles", "1");

    // 12000 * 1.5 / (2000 * 0.2)
    assertDefense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 55));
    assertReport(45);
  }

  @Test
  public void attack_thePlanetDefendsItsMoon() {
    var moon = fixtures.moon(bob, 1, 5, 2);
    defense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 100, UnitKind.ANTI_BALLISTIC_MISSILE, 1));
    defense(moon, Map.of(UnitKind.ROCKET_LAUNCHER, 100));

    var arrivalAt = fire("numMissiles", "2", "kind", "MOON");

    assertDefense(target, Map.of(UnitKind.ROCKET_LAUNCHER, 100, UnitKind.ANTI_BALLISTIC_MISSILE, 0));
    assertDefense(moon, Map.of(UnitKind.ROCKET_LAUNCHER, 40));
    assertThat(body(target).getUpdatedAt()).isEqualTo(arrivalAt);
    assertThat(body(moon).getUpdatedAt()).isEqualTo(arrivalAt);
    assertThat(activityService.getBodyActivity(moon)).isEqualTo(arrivalAt.toInstant().getEpochSecond());
  }

  @Test
  public void send_refused() {
    fixtures.planet(alice, 1, 5, 3);
    fixtures.planet(bob, 1, 6, 2);
    fixtures.planet(bob, 2, 1, 2);

    // Level 1 of the impulse drive reaches four systems.
    assertRefused("TARGET_OUT_OF_RANGE", "system", "6");
    assertRefused("TARGET_OUT_OF_RANGE", "galaxy", "2", "system", "1");
    assertRefused("BODY_DOES_NOT_EXIST", "position", "4");
    assertRefused("BODY_DOES_NOT_EXIST", "kind", "MOON");
    assertRefused("WRONG_TARGET_USER", "position", "3");
    assertRefused("NOT_ENOUGH_UNITS", "numMissiles", "6");
    assertThat(post("numMissiles", "0")).hasStatus(HttpStatus.BAD_REQUEST);
    for (var kind : List.of(UnitKindDto.SMALL_CARGO, UnitKindDto.ANTI_BALLISTIC_MISSILE,
        UnitKindDto.INTERPLANETARY_MISSILE)) {
      assertThatThrownBy(() -> flightService.sendMissiles(home, planetAt(1, 5, 2), 1, kind)).as("" + kind)
          .isInstanceOf(WrongMainTargetException.class);
    }

    fixtures.inTransaction(() -> userRepository.findById(bob).orElseThrow().setVacationUntil(Fixtures.now()));
    assertRefused("TARGET_ON_VACATION");
    technologies(alice, Map.of());
    assertRefused("TARGET_OUT_OF_RANGE");
  }

  @Test
  public void send_noobProtection() {
    var carol = fixtures.user("carol");
    fixtures.planet(carol, 1, 5, 4);

    assertRefused("NOOB_PROTECTION", "position", "4");
    // bob is too strong.
    fixtures.rank(Map.of(alice, 1000, bob, 5001));
    assertRefused("NOOB_PROTECTION");
  }

  @Test
  public void send_lostRace() {
    assertThat(flights.loseRace("bodies", home, this::post))
        .hasRedirectedUrl("/flights/send-missiles?body=" + home + "&error=CONCURRENCY");
    assertThat(flightRepository.count()).isZero();
    assertThat(body(home).getUnitsCount(UnitKind.INTERPLANETARY_MISSILE)).isEqualTo(5);
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  private void technologies(long user, Map<TechnologyKind, Integer> technologies) {
    fixtures.inTransaction(() -> userRepository.findById(user).orElseThrow().setTechnologies(technologies));
  }

  private void defense(long body, Map<UnitKind, Integer> units) {
    fixtures.inTransaction(() -> units.forEach(body(body)::setUnitsCount));
  }

  // Two missiles at the rocket launchers of bob's planet, but for the changes: names and values in turn.
  private MvcTestResult post(String... changes) {
    var params = new HashMap<>(Map.of("body", "" + home, "galaxy", "1", "system", "5", "position", "2", "kind",
        "PLANET", "numMissiles", "2", "mainTarget", "ROCKET_LAUNCHER"));
    for (var i = 0; i < changes.length; i += 2) {
      params.put(changes[i], changes[i + 1]);
    }
    var request = mvc.post().uri("/flights/send-missiles").with(fixtures.signedIn(alice)).with(csrf());
    params.forEach(request::param);
    return request.exchange();
  }

  // Returns the time of the impact.
  private Date fire(String... changes) {
    assertThat(post(changes)).hasRedirectedUrl("/flights?body=" + home);
    return events.runNext();
  }

  private void assertRefused(String error, String... changes) {
    assertThat(post(changes)).as(error + " " + List.of(changes))
        .hasRedirectedUrl("/flights/send-missiles?body=" + home + "&error=" + error);
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
    assertThat(body(home).getUnitsCount(UnitKind.INTERPLANETARY_MISSILE)).isEqualTo(5);
  }

  private void assertDefense(long body, Map<UnitKind, Integer> units) {
    assertThat(body(body).getUnits()).containsAllEntriesOf(units);
  }

  // Only the target gets one.
  private void assertReport(double destroyed) {
    assertThat(otherReportRepository.findAll()).singleElement()
        .extracting(report -> report.getUser().getId(), OtherReport::getKind, OtherReport::getParam)
        .containsExactly(bob, OtherReportKind.MISSILE_ATTACK, destroyed);
  }
}
