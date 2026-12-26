package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.BuildingKindDto;
import com.github.retro_game.retro_game.dto.ShipyardQueueEntryDto;
import com.github.retro_game.retro_game.dto.ShipyardQueueErrorDto;
import com.github.retro_game.retro_game.dto.UnitDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.dto.UnitTypeDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.ShipyardQueueEntry;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.service.BuildingsService;
import com.github.retro_game.retro_game.service.ShipyardService;
import com.github.retro_game.retro_game.service.impl.BodyServiceInternal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// The shipyard queue from the player's request to the finished units. It has no events: units are finished when their
// planet is brought forward, which every page and every event does.
public class ShipyardIntegrationTest extends IntegrationTest {
  // More than the storage holds, so nothing is produced and the resources are exact.
  private static final double RICH = 1e6;

  @Autowired
  private ShipyardService shipyardService;
  @Autowired
  private BuildingsService buildingsService;
  @Autowired
  private BodyServiceInternal bodyServiceInternal;
  @Autowired
  private BodyRepository bodyRepository;

  private long alice;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice", user -> user.setTechnologies(Map.of(TechnologyKind.ENERGY_TECHNOLOGY, 1,
        TechnologyKind.LASER_TECHNOLOGY, 3, TechnologyKind.COMBUSTION_DRIVE, 2, TechnologyKind.IMPULSE_DRIVE, 1,
        TechnologyKind.SHIELDING_TECHNOLOGY, 6)));
  }

  @Test
  public void build_fromThePage() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 1));

    assertThat(mvc.post().uri("/shipyard/build").param("body", "" + planet).param("type", "DEFENSE")
        .param("kind", "ROCKET_LAUNCHER").param("count", "3").with(fixtures.signedIn(alice)).with(csrf()))
        .hasRedirectedUrl("/shipyard?body=" + planet + "&type=DEFENSE");

    assertResources(planet, RICH - 6000, RICH, RICH);
    assertQueue(planet, entry(UnitKind.ROCKET_LAUNCHER, 3));
    assertUnits(planet, Map.of());
    // Each takes 1.44 * 2000 / 2.
    var start = startOfTheQueue(planet);
    assertThat(mvc.get().uri("/shipyard").param("body", "" + planet).param("type", "DEFENSE")
        .with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("data-timer=\"" + start.plusSeconds(3 * 1440).getEpochSecond() + "\"")
        .contains("0 → 3");

    bringForward(planet, start.plusSeconds(1439));
    assertUnits(planet, Map.of());
    bringForward(planet, start.plusSeconds(1440));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 1));
    assertQueue(planet, entry(UnitKind.ROCKET_LAUNCHER, 2));
    bringForward(planet, start.plusSeconds(3 * 1440));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 3));
    assertIdle(planet);
    assertResources(planet, RICH - 6000, RICH, RICH);
  }

  @Test
  public void queue_finishesWhenThePageSays() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 2));
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 2);
    build(planet, UnitKindDto.LIGHT_LASER, 1);
    build(planet, UnitKindDto.SMALL_CARGO, 2);
    // Everything is paid for at once.
    assertResources(planet, RICH - 4000 - 1500 - 4000, RICH - 500 - 4000, RICH);

    // 2 * 960, 960 and 2 * 1920 seconds.
    var start = startOfTheQueue(planet);
    var queue = shownQueue(planet);
    assertThat(queue)
        .extracting(ShipyardQueueEntryDto::kind, ShipyardQueueEntryDto::count, entry -> entry.cost().getMetal(),
            entry -> Duration.between(start, entry.finishAt().toInstant()).toSeconds())
        .containsExactly(
            tuple(UnitKindDto.ROCKET_LAUNCHER, 2, 4000.0, 1920L),
            tuple(UnitKindDto.LIGHT_LASER, 1, 1500.0, 2880L),
            tuple(UnitKindDto.SMALL_CARGO, 2, 4000.0, 6720L));

    bringForward(planet, start.plusSeconds(1919));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 1));
    bringForward(planet, start.plusSeconds(1920));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 2));
    bringForward(planet, start.plusSeconds(2880));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 2, UnitKind.LIGHT_LASER, 1));

    bringForward(planet, start.plusSeconds(6719));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 2, UnitKind.LIGHT_LASER, 1, UnitKind.SMALL_CARGO, 1));
    assertQueue(planet, entry(UnitKind.SMALL_CARGO, 1));
    assertThat(shownQueue(planet).getFirst().finishAt()).isEqualTo(queue.getLast().finishAt());
    bringForward(planet, start.plusSeconds(6720));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 2, UnitKind.LIGHT_LASER, 1, UnitKind.SMALL_CARGO, 2));
    assertIdle(planet);
  }

  @Test
  public void queue_severalUnitsASecond() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 2, BuildingKind.NANITE_FACTORY, 11));
    // 960 seconds / 2^11
    assertThat(shownUnit(planet, UnitKindDto.ROCKET_LAUNCHER).buildingTime()).isEqualTo(468);
    // Ahead of the clock, or some would be finished between the requests.
    bringForward(planet, Fixtures.now().toInstant().plusSeconds(3600));
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 5);
    build(planet, UnitKindDto.LIGHT_LASER, 3);

    // Two in a second. The light lasers wait for the next full second.
    var start = startOfTheQueue(planet);
    assertThat(shownQueue(planet)).extracting(entry -> entry.finishAt().toInstant())
        .containsExactly(start.plusSeconds(3), start.plusSeconds(5));
    bringForward(planet, start.plusSeconds(1));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 2));
    bringForward(planet, start.plusSeconds(3));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 5));
    bringForward(planet, start.plusSeconds(4));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 5, UnitKind.LIGHT_LASER, 2));
    bringForward(planet, start.plusSeconds(5));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 5, UnitKind.LIGHT_LASER, 3));
    assertIdle(planet);
  }

  // It makes no difference how often the player looks.
  @Test
  public void queue_finishesTheSameInStepsAsAtOnce() {
    var steps = planet(Map.of(BuildingKind.SHIPYARD, 2));
    var once = planet(2, Map.of(BuildingKind.SHIPYARD, 2));
    for (var planet : List.of(steps, once)) {
      build(planet, UnitKindDto.ROCKET_LAUNCHER, 2);
      build(planet, UnitKindDto.LIGHT_LASER, 1);
      build(planet, UnitKindDto.SMALL_CARGO, 2);
    }

    var stepsStart = startOfTheQueue(steps);
    for (var seconds = 700; seconds <= 6300; seconds += 700) {
      bringForward(steps, stepsStart.plusSeconds(seconds));
    }
    var onceStart = startOfTheQueue(once);
    bringForward(once, onceStart.plusSeconds(6300));

    for (var planet : List.of(steps, once)) {
      assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 2, UnitKind.LIGHT_LASER, 1, UnitKind.SMALL_CARGO, 1));
      assertQueue(planet, entry(UnitKind.SMALL_CARGO, 1));
    }
    // When the second small cargo was started.
    assertThat(startOfTheQueue(steps)).isEqualTo(stepsStart.plusSeconds(4800));
    assertThat(startOfTheQueue(once)).isEqualTo(onceStart.plusSeconds(4800));
  }

  @Test
  public void build_joinsTheLastEntry() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 2));
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 2);
    var start = startOfTheQueue(planet);
    bringForward(planet, start.plusSeconds(1000));

    build(planet, UnitKindDto.ROCKET_LAUNCHER, 3);
    build(planet, UnitKindDto.LIGHT_LASER, 1);
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 1);

    assertQueue(planet, entry(UnitKind.ROCKET_LAUNCHER, 4), entry(UnitKind.LIGHT_LASER, 1),
        entry(UnitKind.ROCKET_LAUNCHER, 1));
    // The running unit goes on.
    bringForward(planet, start.plusSeconds(1920));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 2));
  }

  @Test
  public void build_afterTheQueueHasFinished() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 2));
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 1);
    var start = startOfTheQueue(planet);
    bringForward(planet, start.plusSeconds(5000));
    assertIdle(planet);

    // The idle time doesn't count.
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 1);
    assertThat(startOfTheQueue(planet)).isEqualTo(start.plusSeconds(5000));
    bringForward(planet, start.plusSeconds(5959));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 1));
    bringForward(planet, start.plusSeconds(5960));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 2));
  }

  @Test
  public void queue_isFasterAfterANewShipyardLevel() {
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 2, BuildingKind.SHIPYARD, 1));
    fixtures.actAs(alice);
    buildingsService.construct(planet, BuildingKindDto.SHIPYARD);
    var levelAt = buildingsService.getBuildingsAndQueuePair(planet).queue().getFirst().finishAt().toInstant();
    // The first unit is finished together with the building.
    fixtures.inTransaction(() -> {
      var body = body(planet);
      body.setShipyardQueue(List.of(entry(UnitKind.ROCKET_LAUNCHER, 2)));
      body.setShipyardStartAt(Date.from(levelAt.minusSeconds(1440)));
    });

    events.runNext();
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 1));

    // 2880 / 3
    bringForward(planet, levelAt.plusSeconds(959));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 1));
    bringForward(planet, levelAt.plusSeconds(960));
    assertUnits(planet, Map.of(UnitKind.ROCKET_LAUNCHER, 2));
  }

  @Test
  public void satellites_giveEnergyOnceTheyAreFinished() {
    // It makes no difference how often the player looks.
    for (var visits : List.of(1, 8)) {
      var planet = planetWithMetalMine(visits, 10, Map.of(BuildingKind.SHIPYARD, 1));
      fixtures.inTransaction(() -> body(planet).setResources(new Resources(2000, RICH, RICH)));
      build(planet, UnitKindDto.ROCKET_LAUNCHER, 1);
      build(planet, UnitKindDto.SOLAR_SATELLITE, 3);

      var start = startOfTheQueue(planet);
      for (var visit = 1; visit <= visits; visit++) {
        bringForward(planet, start.plusSeconds(9360 / visits * visit));
      }

      // 0.4 hours for each unit and an hour with all of them. The mine lacks energy, so an hour gives 20, 109, 199 and
      // 289 metal with 0 to 3 satellites.
      assertThat(body(planet).getResources().getMetal()).as("%d visits", visits)
          .isCloseTo(0.4 * (20 + 20 + 109 + 199) + 289, within(0.05));
    }
  }

  @Test
  public void satellites_moreThanTheMinesNeed() {
    var planet = planetWithMetalMine(1, 1, Map.of(BuildingKind.SHIPYARD, 1));
    build(planet, UnitKindDto.SOLAR_SATELLITE, 3);
    bringForward(planet, startOfTheQueue(planet).plusSeconds(3 * 1440));

    // The first one is enough for the mine: 20 metal an hour before it, and 53 after it.
    assertThat(body(planet).getResources().getMetal()).isCloseTo(0.4 * 20 + 0.8 * 53, within(0.05));
    assertUnits(planet, Map.of(UnitKind.SOLAR_SATELLITE, 3));
  }

  @Test
  public void satellites_severalInASecond() {
    var planet = planetWithMetalMine(1, 10, Map.of(BuildingKind.SHIPYARD, 1, BuildingKind.NANITE_FACTORY, 12));
    // Ahead of the clock, or some would be finished between the requests.
    bringForward(planet, Fixtures.now().toInstant().plusSeconds(3600));
    var metal = body(planet).getResources().getMetal();
    build(planet, UnitKindDto.SOLAR_SATELLITE, 5);
    bringForward(planet, startOfTheQueue(planet).plusSeconds(3));

    // Two in a second. An hour gives 20, 199 and 379 metal with 0, 2 and 4 satellites.
    assertThat(body(planet).getResources().getMetal()).isCloseTo(metal + (20 + 199 + 379) / 3600.0, within(1e-6));
    assertUnits(planet, Map.of(UnitKind.SOLAR_SATELLITE, 5));
    assertIdle(planet);
  }

  @Test
  public void build_requirementsNotMet() {
    assertRefused(planet(Map.of()), UnitKindDto.ROCKET_LAUNCHER, 1, ShipyardQueueErrorDto.REQUIREMENTS_NOT_MET);
    // It needs level 2 of the silo.
    var smallSilo = planet(2, Map.of(BuildingKind.SHIPYARD, 1, BuildingKind.MISSILE_SILO, 1));
    assertRefused(smallSilo, UnitKindDto.ANTI_BALLISTIC_MISSILE, 1, ShipyardQueueErrorDto.REQUIREMENTS_NOT_MET);

    // The small cargo needs level 2 of the combustion drive.
    for (var level = 0; level <= 1; level++) {
      var technologies = Map.of(TechnologyKind.COMBUSTION_DRIVE, level);
      var user = fixtures.user("user" + level, u -> u.setTechnologies(technologies));
      var planet = fixtures.planet(user, 1, 1, 3 + level, body -> {
        body.setBuildings(Map.of(BuildingKind.SHIPYARD, 2));
        body.setResources(new Resources(RICH, RICH, RICH));
      });
      assertThat(request(user, planet, UnitKindDto.SMALL_CARGO, "1"))
          .hasRedirectedUrl("/shipyard?body=" + planet + "&error=REQUIREMENTS_NOT_MET");
    }
  }

  @Test
  public void build_notEnoughResources() {
    var planet = fixtures.planet(alice, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.SHIPYARD, 1));
      body.setResources(new Resources(19_000, 0, 0));
    });
    assertRefused(planet, UnitKindDto.ROCKET_LAUNCHER, 10, ShipyardQueueErrorDto.NOT_ENOUGH_RESOURCES);
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 9);
    assertRefused(planet, UnitKindDto.ROCKET_LAUNCHER, 1, ShipyardQueueErrorDto.NOT_ENOUGH_RESOURCES);
  }

  @Test
  public void build_oneShieldDomeOfEachKind() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 6));
    var domes = List.of(UnitKindDto.SMALL_SHIELD_DOME, UnitKindDto.LARGE_SHIELD_DOME);
    for (var dome : domes) {
      assertRefused(planet, dome, 2, ShipyardQueueErrorDto.TOO_MANY_SHIELD_DOMES);
      build(planet, dome, 1);
    }
    for (var dome : domes) {
      assertRefused(planet, dome, 1, ShipyardQueueErrorDto.SHIELD_DOME_ALREADY_IN_QUEUE);
    }

    bringForward(planet, startOfTheQueue(planet).plusSeconds(100_000));
    assertUnits(planet, Map.of(UnitKind.SMALL_SHIELD_DOME, 1, UnitKind.LARGE_SHIELD_DOME, 1));
    for (var dome : domes) {
      assertRefused(planet, dome, 1, ShipyardQueueErrorDto.SHIELD_DOME_ALREADY_BUILT);
    }
  }

  @Test
  public void build_asManyMissilesAsTheSiloHolds() {
    // It holds 40. An interplanetary missile takes the place of two.
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 1, BuildingKind.MISSILE_SILO, 4));
    fixtures.inTransaction(() -> {
      body(planet).setUnitsCount(UnitKind.ANTI_BALLISTIC_MISSILE, 10);
      body(planet).setUnitsCount(UnitKind.INTERPLANETARY_MISSILE, 5);
    });
    build(planet, UnitKindDto.INTERPLANETARY_MISSILE, 5);
    assertRefused(planet, UnitKindDto.ANTI_BALLISTIC_MISSILE, 11, ShipyardQueueErrorDto.NOT_ENOUGH_CAPACITY);
    build(planet, UnitKindDto.ANTI_BALLISTIC_MISSILE, 9);
    assertRefused(planet, UnitKindDto.INTERPLANETARY_MISSILE, 1, ShipyardQueueErrorDto.NOT_ENOUGH_CAPACITY);
    build(planet, UnitKindDto.ANTI_BALLISTIC_MISSILE, 1);
    assertRefused(planet, UnitKindDto.ANTI_BALLISTIC_MISSILE, 1, ShipyardQueueErrorDto.NOT_ENOUGH_CAPACITY);

    bringForward(planet, startOfTheQueue(planet).plusSeconds(200_000));
    assertUnits(planet, Map.of(UnitKind.ANTI_BALLISTIC_MISSILE, 20, UnitKind.INTERPLANETARY_MISSILE, 10));
    assertRefused(planet, UnitKindDto.ANTI_BALLISTIC_MISSILE, 1, ShipyardQueueErrorDto.NOT_ENOUGH_CAPACITY);
    assertRefused(planet, UnitKindDto.INTERPLANETARY_MISSILE, 1, ShipyardQueueErrorDto.NOT_ENOUGH_CAPACITY);
  }

  @Test
  public void missiles_moreThanTheSiloHolds() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 1, BuildingKind.MISSILE_SILO, 5));
    fixtures.inTransaction(() -> body(planet).setUnitsCount(UnitKind.ANTI_BALLISTIC_MISSILE, 50));
    fixtures.actAs(alice);
    buildingsService.destroy(planet, BuildingKindDto.MISSILE_SILO);
    events.runNext();

    // The missiles stay, although the silo holds only 40 now.
    assertUnits(planet, Map.of(UnitKind.ANTI_BALLISTIC_MISSILE, 50));
    assertThat(mvc.get().uri("/shipyard").param("body", "" + planet).with(fixtures.signedIn(alice))).hasStatusOk();
    for (var missile : List.of(UnitKindDto.ANTI_BALLISTIC_MISSILE, UnitKindDto.INTERPLANETARY_MISSILE)) {
      assertThat(shownUnit(planet, missile).maxBuildable()).isZero();
      assertRefused(planet, missile, 1, ShipyardQueueErrorDto.NOT_ENOUGH_CAPACITY);
    }
  }

  @Test
  public void build_wrongCount() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 1));
    for (var count : List.of("0", "-1", "99999999999", "")) {
      assertThat(request(alice, planet, UnitKindDto.ROCKET_LAUNCHER, count)).as(count)
          .hasStatus(HttpStatus.BAD_REQUEST);
    }
    assertIdle(planet);
    assertResources(planet, RICH, RICH, RICH);
  }

  // The page offers exactly as many units as a request may ask for.
  @Test
  public void page_offersWhatIsAccepted() {
    var planet = planet(Map.of());
    var rich = new Resources(RICH, RICH, RICH);
    assertOffersWhatIsAccepted(planet, Map.of(), rich, Map.of());
    var buildings = Map.of(BuildingKind.SHIPYARD, 6, BuildingKind.MISSILE_SILO, 4);
    assertOffersWhatIsAccepted(planet, buildings, rich, Map.of());
    // Each resource is the scarce one for some unit.
    assertOffersWhatIsAccepted(planet, buildings, new Resources(100_000, 21_000, 9_000), Map.of());
    assertOffersWhatIsAccepted(planet, buildings, rich,
        Map.of(UnitKind.SMALL_SHIELD_DOME, 1, UnitKind.ANTI_BALLISTIC_MISSILE, 11, UnitKind.INTERPLANETARY_MISSILE, 6));
  }

  @Test
  public void page_showsTheChosenType() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 6));
    fixtures.actAs(alice);
    var all = shownKinds(planet, null);
    var fleet = shownKinds(planet, UnitTypeDto.FLEET);
    var defense = shownKinds(planet, UnitTypeDto.DEFENSE);

    assertThat(fleet).contains(UnitKindDto.SMALL_CARGO).doesNotContain(UnitKindDto.ROCKET_LAUNCHER);
    assertThat(defense).contains(UnitKindDto.ROCKET_LAUNCHER).doesNotContain(UnitKindDto.SMALL_CARGO);
    assertThat(all).containsExactlyInAnyOrderElementsOf(Stream.concat(fleet.stream(), defense.stream()).toList());
    // Those without their requirements are hidden.
    assertThat(all).doesNotContain(UnitKindDto.DEATH_STAR);
  }

  @Test
  public void page_showsWhatIsMissing() {
    var planet = fixtures.planet(alice, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.SHIPYARD, 1));
      body.setResources(new Resources(0, 20_000, 200));
    });
    // It costs 2000 crystal and 500 deuterium.
    var satellite = shownUnit(planet, UnitKindDto.SOLAR_SATELLITE);
    assertThat(satellite.buildingTime()).isEqualTo(1_440_000);
    assertThat(satellite.maxBuildable()).isZero();
    assertThat(satellite.missingResources().getCrystal()).isZero();
    assertThat(satellite.missingResources().getDeuterium()).isEqualTo(300);
    assertThat(satellite.neededSmallCargoes()).isEqualTo(1);
  }

  @Test
  public void pages_countTheQueue() {
    var planet = planet(Map.of(BuildingKind.SHIPYARD, 2));
    fixtures.inTransaction(() -> body(planet).setUnitsCount(UnitKind.ROCKET_LAUNCHER, 7));
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 2);
    build(planet, UnitKindDto.LIGHT_LASER, 1);
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 3);

    for (var page : List.of("/shipyard", "/empire")) {
      assertThat(mvc.get().uri(page).param("body", "" + planet).with(fixtures.signedIn(alice))).as(page)
          .hasStatusOk()
          .bodyText().contains("7 → 12").contains("0 → 1");
    }
  }

  @Test
  public void page_satellitesForTheLackingEnergy() {
    var planet = fixtures.planet(alice, 1, 1, 1, body -> {
      body.setTemperature(40);
      body.setBuildings(Map.of(BuildingKind.SHIPYARD, 1, BuildingKind.METAL_MINE, 10));
      body.setResources(new Resources(RICH, RICH, RICH));
    });
    // The mine uses 260, and a satellite gives 30.
    assertThat(mvc.get().uri("/shipyard").param("body", "" + planet).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("data-set-for=\"count_SOLAR_SATELLITE\" data-set-value=\"9\"");

    // Those in the queue are on their way.
    build(planet, UnitKindDto.SOLAR_SATELLITE, 4);
    build(planet, UnitKindDto.ROCKET_LAUNCHER, 1);
    build(planet, UnitKindDto.SOLAR_SATELLITE, 2);
    assertThat(mvc.get().uri("/shipyard").param("body", "" + planet).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("data-set-for=\"count_SOLAR_SATELLITE\" data-set-value=\"3\"");
    build(planet, UnitKindDto.SOLAR_SATELLITE, 4);
    assertThat(mvc.get().uri("/shipyard").param("body", "" + planet).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("Solar Satellite").doesNotContain("Needed satellites");
  }

  @Test
  public void errors_haveAMessage() {
    var planet = planet(Map.of());
    for (var error : ShipyardQueueErrorDto.values()) {
      assertThat(mvc.get().uri("/shipyard").param("body", "" + planet).param("error", error.name())
          .with(fixtures.signedIn(alice)))
          .hasStatusOk()
          .bodyText().contains("<td class=\"error\">").doesNotContain("??");
    }
  }

  private long planet(Map<BuildingKind, Integer> buildings) {
    return planet(1, buildings);
  }

  private long planet(int position, Map<BuildingKind, Integer> buildings) {
    return fixtures.planet(alice, 1, 1, position, body -> {
      body.setBuildings(buildings);
      body.setResources(new Resources(RICH, RICH, RICH));
    });
  }

  // The mine has no energy but from satellites, 30 from each.
  private long planetWithMetalMine(int system, int level, Map<BuildingKind, Integer> buildings) {
    return fixtures.planet(alice, 1, system, 1, body -> {
      body.setTemperature(40);
      body.setBuildings(buildings);
      body.setBuildingLevel(BuildingKind.METAL_MINE, level);
      body.setResources(new Resources(0, RICH, RICH));
    });
  }

  private void build(long body, UnitKindDto kind, int count) {
    assertThat(request(alice, body, kind, "" + count)).hasRedirectedUrl("/shipyard?body=" + body);
  }

  private MvcTestResult request(long userId, long body, UnitKindDto kind, String count) {
    return mvc.post().uri("/shipyard/build").param("body", "" + body).param("kind", "" + kind).param("count", count)
        .with(fixtures.signedIn(userId)).with(csrf()).exchange();
  }

  private void assertRefused(long bodyId, UnitKindDto kind, int count, ShipyardQueueErrorDto error) {
    var body = body(bodyId);

    assertThat(request(alice, bodyId, kind, "" + count))
        .hasRedirectedUrl("/shipyard?body=" + bodyId + "&error=" + error);

    assertThat(body(bodyId).getShipyardQueue()).isEqualTo(body.getShipyardQueue());
    assertThat(body(bodyId).getShipyardStartAt()).isEqualTo(body.getShipyardStartAt());
    assertThat(body(bodyId).getResources()).usingRecursiveComparison().isEqualTo(body.getResources());
  }

  private void assertOffersWhatIsAccepted(long planet, Map<BuildingKind, Integer> buildings, Resources resources,
                                          Map<UnitKind, Integer> units) {
    for (var kind : UnitKindDto.values()) {
      // A queue can't be cancelled, so start again for each kind.
      fixtures.inTransaction(() -> {
        var body = body(planet);
        body.setBuildings(buildings);
        body.setResources(new Resources(resources));
        body.setUnits(units);
        body.setShipyardQueue(List.of());
        body.setShipyardStartAt(null);
      });
      fixtures.actAs(alice);
      var offered = shipyardService.getUnitsAndQueuePair(planet, null).units().stream()
          .filter(unit -> unit.kind() == kind).mapToInt(UnitDto::maxBuildable).sum();

      assertThat(request(alice, planet, kind, "" + (offered + 1)).getResponse().getRedirectedUrl()).as("%s", kind)
          .contains("&error=");
      if (offered > 0) {
        build(planet, kind, offered);
      }
    }
  }

  private UnitDto shownUnit(long body, UnitKindDto kind) {
    fixtures.actAs(alice);
    return shipyardService.getUnitsAndQueuePair(body, null).units().stream().filter(unit -> unit.kind() == kind)
        .findFirst().orElseThrow();
  }

  private List<UnitKindDto> shownKinds(long body, UnitTypeDto type) {
    return shipyardService.getUnitsAndQueuePair(body, type).units().stream().map(UnitDto::kind).toList();
  }

  private List<ShipyardQueueEntryDto> shownQueue(long body) {
    fixtures.actAs(alice);
    return shipyardService.getUnitsAndQueuePair(body, null).queue();
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  // When the running unit was started.
  private Instant startOfTheQueue(long body) {
    return body(body).getShipyardStartAt().toInstant();
  }

  private void bringForward(long body, Instant at) {
    fixtures.inTransaction(() -> bodyServiceInternal.updateResourcesAndShipyard(body(body), Date.from(at)));
  }

  private void assertResources(long body, double metal, double crystal, double deuterium) {
    assertThat(body(body).getResources()).usingRecursiveComparison()
        .isEqualTo(new Resources(metal, crystal, deuterium));
  }

  private void assertUnits(long body, Map<UnitKind, Integer> units) {
    assertThat(body(body).getUnits().entrySet().stream().filter(entry -> entry.getValue() != 0)
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue))).isEqualTo(units);
  }

  private void assertQueue(long body, ShipyardQueueEntry... entries) {
    assertThat(body(body).getShipyardQueue()).containsExactly(entries);
  }

  private void assertIdle(long body) {
    assertThat(body(body).getShipyardQueue()).isEmpty();
    assertThat(body(body).getShipyardStartAt()).isNull();
  }

  private static ShipyardQueueEntry entry(UnitKind kind, int count) {
    return new ShipyardQueueEntry(kind, count);
  }
}
