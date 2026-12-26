package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.CoordinatesDto;
import com.github.retro_game.retro_game.dto.CoordinatesKindDto;
import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.Mission;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.EventRepository;
import com.github.retro_game.retro_game.repository.FlightRepository;
import com.github.retro_game.retro_game.repository.UserRepository;
import com.github.retro_game.retro_game.service.FlightService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.github.retro_game.retro_game.integration.Flights.NO_CARGO;
import static com.github.retro_game.retro_game.integration.Flights.assertResources;
import static com.github.retro_game.retro_game.integration.Flights.between;
import static com.github.retro_game.retro_game.integration.Flights.planetAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// What a fleet takes along, how long it flies, and who may not send one. Moons produce nothing, so the resources are
// exact.
public class SendFleetIntegrationTest extends IntegrationTest {
  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private EventRepository eventRepository;
  @Autowired
  private FlightRepository flightRepository;
  @Autowired
  private FlightService flightService;
  @Autowired
  private JdbcTemplate jdbcTemplate;
  @Autowired
  private UserRepository userRepository;

  private long alice;
  private long home;
  private long bob;
  private long target;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice");
    technologies(Map.of(TechnologyKind.COMPUTER_TECHNOLOGY, 15));
    home = fixtures.moon(alice, 1, 1, 1, body -> {
      body.setResources(new Resources(10000.5, 20000, 10000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 105, UnitKind.COLONY_SHIP, 20, UnitKind.RECYCLER, 1,
          UnitKind.ESPIONAGE_PROBE, 3, UnitKind.SOLAR_SATELLITE, 4, UnitKind.ROCKET_LAUNCHER, 5));
    });
    bob = fixtures.user("bob");
    target = fixtures.moon(bob, 1, 1, 2);
  }

  @Test
  public void send_timeAndFuel() {
    var ship = Map.of(UnitKindDto.COLONY_SHIP, 1);
    // From the moon to its own planet, to another position, system and galaxy.
    assertTimeAndFuel(planetAt(1, 1, 1), ship, 10, 505, 2);
    assertTimeAndFuel(planetAt(1, 1, 4), ship, 10, 7062, 117);
    assertTimeAndFuel(planetAt(1, 6, 1), ship, 10, 12483, 364);
    assertTimeAndFuel(planetAt(2, 1, 1), ship, 10, 31315, 2287);
    // The last system and the last galaxy are next to the first.
    assertTimeAndFuel(planetAt(1, 500, 1), ship, 10, 11713, 320);
    assertTimeAndFuel(planetAt(5, 1, 1), ship, 10, 31315, 2287);
    // Slower is cheaper.
    assertTimeAndFuel(planetAt(1, 1, 4), ship, 5, 14115, 66);
    assertTimeAndFuel(planetAt(1, 1, 4), ship, 1, 70533, 36);
    // The slowest ship sets the speed, and the faster ones save fuel.
    assertTimeAndFuel(planetAt(1, 6, 1), Map.of(UnitKindDto.COLONY_SHIP, 1, UnitKindDto.SMALL_CARGO, 100), 10, 12483,
        628);

    technologies(Map.of(TechnologyKind.COMPUTER_TECHNOLOGY, 15, TechnologyKind.IMPULSE_DRIVE, 3));
    assertTimeAndFuel(planetAt(1, 1, 4), ship, 10, 5585, 117);
  }

  @Test
  public void send_takesWhatIsThere() {
    // Satellites and defense don't fly.
    assertThat(post("units[SMALL_CARGO]", "200", "units[LARGE_CARGO]", "3", "units[SOLAR_SATELLITE]", "4",
        "units[ROCKET_LAUNCHER]", "5", "metal", "99999", "crystal", "99999", "deuterium", "99999"))
        .hasRedirectedUrl("/flights?body=" + home);

    // The fuel comes first: 1 + 105 * 10 * 1005 / 35000 * (1 + 1)^2, rounded.
    var flight = flights.only();
    assertThat(flight.getUnits()).containsAllEntriesOf(Map.of(UnitKind.SMALL_CARGO, 105, UnitKind.LARGE_CARGO, 0,
        UnitKind.SOLAR_SATELLITE, 0, UnitKind.ROCKET_LAUNCHER, 0));
    assertResources(flight.getResources(), 10000, 20000, 9878);
    assertResources(body(home), 0.5, 0, 0);
    assertThat(body(home).getUnits()).containsAllEntriesOf(Map.of(UnitKind.SMALL_CARGO, 0, UnitKind.COLONY_SHIP, 20,
        UnitKind.SOLAR_SATELLITE, 4, UnitKind.ROCKET_LAUNCHER, 5));
    assertThat(flight.getMission()).isEqualTo(Mission.TRANSPORT);
    assertThat(flight.getTargetUser().getId()).isEqualTo(bob);
    assertThat(flight.getTargetBody().getId()).isEqualTo(target);
  }

  // Metal is loaded first, then crystal, then deuterium.
  @Test
  public void send_loadsWhatFits() {
    assertThat(post("units[SMALL_CARGO]", "3", "metal", "9000", "crystal", "99999", "deuterium", "5"))
        .hasRedirectedUrl("/flights?body=" + home);

    // 3 * 5000 without the fuel, 1 + 3 * 10 * 1005 / 35000 * (1 + 1)^2.
    assertResources(flights.only().getResources(), 9000, 5996, 0);
    assertResources(body(home), 1000.5, 14004, 9996);
  }

  @Test
  public void send_untilTheSlotsAreFull() {
    technologies(Map.of(TechnologyKind.COMPUTER_TECHNOLOGY, 1));
    assertThat(post()).hasRedirectedUrl("/flights?body=" + home);
    assertThat(sendPage()).bodyText().contains("(<span>1</span> / <span>2</span>)");
    assertThat(post()).hasRedirectedUrl("/flights?body=" + home);

    assertRefused("NO_MORE_FREE_SLOTS");
    assertThat(sendPage()).bodyText().contains("(<span>2</span> / <span>2</span>)");
    assertThat(mvc.get().uri("/flights").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("(<span>2</span> / <span>2</span>)");
  }

  @Test
  public void send_refused() {
    fixtures.rankEqually(alice, bob);
    fixtures.moon(alice, 1, 1, 3);
    fixtures.moon(alice, 3, 1, 1);

    assertRefused("WRONG_MISSION", "mission", "MISSILE_ATTACK");
    assertRefused("WRONG_TARGET", "position", "1");
    for (var kind : List.of("LARGE_CARGO", "SOLAR_SATELLITE", "ROCKET_LAUNCHER")) {
      assertRefused("NO_UNIT_SELECTED", "units[SMALL_CARGO]", "", "units[" + kind + "]", "1");
    }
    assertRefused("NO_UNIT_SELECTED", "units[SMALL_CARGO]", "-1");
    assertRefused("HOLD_TIME_NOT_SPECIFIED", "mission", "HOLD");

    assertRefused("NO_COLONY_SHIP_SELECTED", "mission", "COLONIZATION", "position", "4", "kind", "PLANET");
    assertRefused("NO_ESPIONAGE_PROBE_SELECTED", "mission", "ESPIONAGE");
    assertRefused("NO_RECYCLER_SELECTED", "mission", "HARVEST", "kind", "DEBRIS_FIELD");

    assertRefused("WRONG_TARGET_KIND", "mission", "COLONIZATION", "position", "4", "units[COLONY_SHIP]", "1");
    assertRefused("WRONG_TARGET_KIND", "mission", "DESTROY", "kind", "PLANET");
    assertRefused("WRONG_TARGET_KIND", "mission", "HARVEST", "units[RECYCLER]", "1");
    assertRefused("WRONG_TARGET_KIND", "kind", "DEBRIS_FIELD");

    assertRefused("BODY_DOES_NOT_EXIST", "kind", "PLANET");
    assertRefused("DEBRIS_FIELD_DOES_NOT_EXIST", "mission", "HARVEST", "kind", "DEBRIS_FIELD", "units[RECYCLER]", "1");

    for (var mission : List.of("ATTACK", "DESTROY", "ESPIONAGE", "HOLD")) {
      assertRefused("WRONG_TARGET_USER", "mission", mission, "position", "3", "holdTime", "1",
          "units[ESPIONAGE_PROBE]", "1");
    }
    assertRefused("WRONG_TARGET_USER", "mission", "DEPLOYMENT");

    // A probe has room for 5, and needs 6 for the way.
    assertRefused("NOT_ENOUGH_CAPACITY", "galaxy", "3", "position", "1", "units[SMALL_CARGO]", "",
        "units[ESPIONAGE_PROBE]", "1");
    jdbcTemplate.update("update bodies set deuterium = 1 where id = ?", home);
    assertRefused("NOT_ENOUGH_DEUTERIUM");
  }

  // Without a ranking everyone is a noob.
  @Test
  public void send_noobProtection() {
    for (var mission : List.of("ATTACK", "DESTROY", "ESPIONAGE", "HOLD")) {
      assertRefused("NOOB_PROTECTION", "mission", mission, "holdTime", "1", "units[ESPIONAGE_PROBE]", "1");
    }

    assertThat(post()).hasRedirectedUrl("/flights?body=" + home);
  }

  // Up to five times the points, in both directions.
  @Test
  public void send_noobProtectionByPoints() {
    var points = List.of(5000, 5001, 200, 199);
    var ranking = new HashMap<>(Map.of(alice, 1000));
    for (var i = 0; i < points.size(); i++) {
      var user = fixtures.user("user" + i);
      fixtures.moon(user, 1, 1, 3 + i);
      ranking.put(user, points.get(i));
    }
    fixtures.rank(ranking);

    for (var mission : List.of("ATTACK", "DESTROY", "ESPIONAGE", "HOLD")) {
      for (var position : List.of("4", "6")) {
        assertRefused("NOOB_PROTECTION", "mission", mission, "position", position, "holdTime", "1",
            "units[ESPIONAGE_PROBE]", "1");
      }
    }
    for (var position : List.of("3", "5")) {
      assertThat(post("mission", "ATTACK", "position", position)).as(position)
          .hasRedirectedUrl("/flights?body=" + home);
    }
  }

  @Test
  public void send_targetOnVacation() {
    fixtures.rankEqually(alice, bob);
    fixtures.inTransaction(() -> userRepository.findById(bob).orElseThrow().setVacationUntil(Fixtures.now()));

    for (var mission : List.of("ATTACK", "DESTROY", "ESPIONAGE", "HOLD", "TRANSPORT")) {
      assertRefused("TARGET_ON_VACATION", "mission", mission, "holdTime", "1", "units[ESPIONAGE_PROBE]", "1");
    }
  }

  @Test
  public void send_badForm() {
    for (var change : List.of(List.of("factor", "0"), List.of("factor", "11"), List.of("galaxy", "6"),
        List.of("system", "501"), List.of("position", "16"), List.of("holdTime", "-1"), List.of("holdTime", "101"),
        List.of("metal", "-1"), List.of("crystal", "-1"), List.of("deuterium", "-1"), List.of("mission", ""),
        List.of("kind", ""))) {
      assertThat(post(change.get(0), change.get(1))).as("" + change).hasStatus(HttpStatus.BAD_REQUEST);
    }
    assertThat(flightRepository.count()).isZero();
  }

  @Test
  public void send_lostRace() {
    assertThat(flights.loseRace("bodies", home, this::post))
        .hasRedirectedUrl("/flights/send?body=" + home + "&error=CONCURRENCY");

    assertNothingSent();
    assertThat(body(home).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(105);
  }

  // The galaxy and the reports link here with a target and units.
  @Test
  public void page_isFilledInFromTheLink() {
    assertThat(mvc.get().uri("/flights/send").param("body", "" + home).param("galaxy", "2").param("system", "34")
        .param("position", "5").param("kind", "DEBRIS_FIELD").param("mission", "HARVEST").param("metal", "123")
        .param("units[RECYCLER]", "77").with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText()
        .contains("name=\"galaxy\" type=\"number\" value=\"2\"")
        .contains("name=\"system\" type=\"number\" value=\"34\"")
        .contains("name=\"position\" type=\"number\" value=\"5\"")
        .containsPattern("<option value=\"DEBRIS_FIELD\"\\s+selected=\"selected\"")
        .containsPattern("<option value=\"HARVEST\"\\s+selected=\"selected\"")
        .containsPattern("name=\"metal\" type=\"number\" value=\"123\"")
        .containsPattern("name=\"units\\[RECYCLER]\"[^>]*value=\"77\"");
  }

  @Test
  public void page_countsTheTechnologies() {
    technologies(Map.of(TechnologyKind.COMBUSTION_DRIVE, 3, TechnologyKind.IMPULSE_DRIVE, 5,
        TechnologyKind.HYPERSPACE_DRIVE, 2, TechnologyKind.WEAPONS_TECHNOLOGY, 1,
        TechnologyKind.SHIELDING_TECHNOLOGY, 2, TechnologyKind.ARMOR_TECHNOLOGY, 3));

    var units = flightService.getFlyableUnits(home);

    assertThat(units).doesNotContainKeys(UnitKindDto.SOLAR_SATELLITE, UnitKindDto.ROCKET_LAUNCHER);
    // 10 % a level, 20 % and 30 %. The small cargo flies with the impulse drive from its level 5 on.
    assertThat(units.get(UnitKindDto.LARGE_CARGO).getSpeed()).isEqualTo(9750);
    assertThat(units.get(UnitKindDto.CRUISER).getSpeed()).isEqualTo(30000);
    assertThat(units.get(UnitKindDto.BATTLESHIP).getSpeed()).isEqualTo(16000);
    var cargo = units.get(UnitKindDto.SMALL_CARGO);
    assertThat(cargo.getCount()).isEqualTo(105);
    assertThat(cargo.getSpeed()).isEqualTo(20000);
    assertThat(cargo.getConsumption()).isEqualTo(20);
    assertThat(cargo.getWeapons()).isEqualTo(5.5);
    assertThat(cargo.getShield()).isEqualTo(12);
    assertThat(cargo.getArmor()).isEqualTo(5200);
  }

  @Test
  public void sendProbes_fromTheGalaxy() {
    fixtures.rankEqually(alice, bob);

    // It asks for more than there are.
    assertProbes(home, 1, 5, null);

    var flight = flights.only();
    assertThat(flight.getMission()).isEqualTo(Mission.ESPIONAGE);
    assertThat(flight.getTargetBody().getId()).isEqualTo(target);
    assertThat(flight.getUnitsCount(UnitKind.ESPIONAGE_PROBE)).isEqualTo(3);
    assertThat(between(flight.getDepartureAt(), flight.getArrivalAt())).isEqualTo(Duration.ofSeconds(45));
  }

  @Test
  public void sendProbes_refused() {
    fixtures.rankEqually(alice, bob);
    fixtures.moon(bob, 3, 1, 2);

    assertProbes(home, 3, 1, "NOT_ENOUGH_CAPACITY");
    assertThat(flights.loseRace("bodies", home, () -> postProbes(home, 1, 1)))
        .bodyJson().extractingPath("$.error").isEqualTo("CONCURRENCY");
    jdbcTemplate.update("update bodies set deuterium = 0 where id = ?", home);
    assertProbes(home, 1, 1, "NOT_ENOUGH_DEUTERIUM");
    assertProbes(fixtures.moon(alice, 1, 1, 3), 1, 1, "NOT_ENOUGH_UNITS");
    assertNothingSent();

    technologies(Map.of());
    jdbcTemplate.update("update bodies set deuterium = 100 where id = ?", home);
    assertProbes(home, 1, 1, null);
    assertProbes(home, 1, 1, "NO_MORE_FREE_SLOTS");
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  private void technologies(Map<TechnologyKind, Integer> technologies) {
    fixtures.inTransaction(() -> userRepository.findById(alice).orElseThrow().setTechnologies(technologies));
  }

  // Needs no body at the target.
  private void assertTimeAndFuel(CoordinatesDto target, Map<UnitKindDto, Integer> units, int factor, int seconds,
                                 int fuel) {
    var deuterium = body(home).getResources().getDeuterium();

    var flight = flights.send(home, MissionDto.COLONIZATION, target, units, factor, NO_CARGO, null);

    var as = target + " at " + factor;
    assertThat(between(flight.getDepartureAt(), flight.getArrivalAt())).as(as).isEqualTo(Duration.ofSeconds(seconds));
    assertThat(between(flight.getArrivalAt(), flight.getReturnAt())).as(as).isEqualTo(Duration.ofSeconds(seconds));
    assertThat(deuterium - body(home).getResources().getDeuterium()).as(as).isEqualTo(fuel);
  }

  // A small cargo with nothing on board to bob's moon, but for the changes: names and values in turn.
  private MvcTestResult post(String... changes) {
    var params = new HashMap<>(Map.of("body", "" + home, "mission", "TRANSPORT", "galaxy", "1", "system", "1",
        "position", "2", "kind", "" + CoordinatesKindDto.MOON, "factor", "10", "units[SMALL_CARGO]", "1"));
    for (var i = 0; i < changes.length; i += 2) {
      params.put(changes[i], changes[i + 1]);
    }
    var request = mvc.post().uri("/flights/send").with(fixtures.signedIn(alice)).with(csrf());
    params.forEach(request::param);
    return request.exchange();
  }

  private void assertRefused(String error, String... changes) {
    var before = state();

    assertThat(post(changes)).as(error + " " + List.of(changes))
        .hasRedirectedUrl("/flights/send?body=" + home + "&error=" + error);

    assertThat(state()).as(error + " " + List.of(changes)).isEqualTo(before);
  }

  // Whatever sending a fleet may change.
  private Map<String, Object> state() {
    return jdbcTemplate.queryForMap("select metal, crystal, deuterium, units::text," +
        " (select count(*) from flights) as flights, (select count(*) from events) as events" +
        " from bodies where id = ?", home);
  }

  private void assertNothingSent() {
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
  }

  private MvcTestResult sendPage() {
    return mvc.get().uri("/flights/send").param("body", "" + home).with(fixtures.signedIn(alice)).exchange();
  }

  private MvcTestResult postProbes(long body, int galaxy, int count) {
    // The script sends no CSRF token.
    return mvc.post().uri("/flights/send-probes").contentType(MediaType.APPLICATION_JSON)
        .content("{\"body\":" + body + ",\"galaxy\":" + galaxy + ",\"system\":1,\"position\":2,\"kind\":\"MOON\"," +
            "\"count\":" + count + "}")
        .with(fixtures.signedIn(alice)).exchange();
  }

  private void assertProbes(long body, int galaxy, int count, String error) {
    var result = postProbes(body, galaxy, count);
    assertThat(result).hasStatusOk().bodyJson().extractingPath("$.success").isEqualTo(error == null);
    assertThat(result).bodyJson().extractingPath("$.error").isEqualTo(error);
  }
}
