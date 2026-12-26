package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.BattleResultDto;
import com.github.retro_game.retro_game.dto.CombatReportCombatantDto;
import com.github.retro_game.retro_game.dto.CombatReportDto;
import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.ResourcesDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.CombatResult;
import com.github.retro_game.retro_game.entity.Coordinates;
import com.github.retro_game.retro_game.entity.CoordinatesKind;
import com.github.retro_game.retro_game.entity.DebrisField;
import com.github.retro_game.retro_game.entity.DebrisFieldKey;
import com.github.retro_game.retro_game.entity.Event;
import com.github.retro_game.retro_game.entity.Flight;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.SimplifiedCombatReport;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.DebrisFieldRepository;
import com.github.retro_game.retro_game.repository.EventRepository;
import com.github.retro_game.retro_game.repository.FlightRepository;
import com.github.retro_game.retro_game.repository.PartyRepository;
import com.github.retro_game.retro_game.repository.SimplifiedCombatReportRepository;
import com.github.retro_game.retro_game.service.CombatReportService;
import com.github.retro_game.retro_game.service.PartyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Date;
import java.util.List;
import java.util.Map;

import static com.github.retro_game.retro_game.integration.Flights.NO_CARGO;
import static com.github.retro_game.retro_game.integration.Flights.assertResources;
import static com.github.retro_game.retro_game.integration.Flights.moonAt;
import static com.github.retro_game.retro_game.integration.Flights.planetAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

// The battles are certain, although their seed is random: one side is overwhelming, or neither can hurt the other.
// alice attacks bob from a moon.
public class BattleIntegrationTest extends IntegrationTest {
  private static final Map<UnitKindDto, Integer> CARGO = Map.of(UnitKindDto.SMALL_CARGO, 1);
  private static final Map<UnitKindDto, Integer> BATTLESHIPS = Map.of(UnitKindDto.BATTLESHIP, 100);

  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private CombatReportService combatReportService;
  @Autowired
  private DebrisFieldRepository debrisFieldRepository;
  @Autowired
  private EventRepository eventRepository;
  @Autowired
  private FlightRepository flightRepository;
  @Autowired
  private JdbcTemplate jdbcTemplate;
  @Autowired
  private PartyRepository partyRepository;
  @Autowired
  private PartyService partyService;
  @Autowired
  private SimplifiedCombatReportRepository simplifiedCombatReportRepository;

  private long alice;
  private long home;
  private long bob;
  private long carol;
  private long carolsHome;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice");
    home = fixtures.moon(alice, 1, 1, 1, body -> {
      body.setResources(new Resources(100000, 100000, 100000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 10, UnitKind.BATTLESHIP, 100, UnitKind.ESPIONAGE_PROBE, 100,
          UnitKind.DEATH_STAR, 1000));
    });
    bob = fixtures.user("bob");
    carol = fixtures.user("carol", user -> user.setTechnologies(Map.of(TechnologyKind.COMPUTER_TECHNOLOGY, 1)));
    carolsHome = fixtures.moon(carol, 1, 1, 3, body -> {
      body.setResources(new Resources(0, 0, 100000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 10, UnitKind.LARGE_CARGO, 1, UnitKind.BATTLESHIP, 100));
    });
    fixtures.rankEqually(alice, bob, carol);
  }

  @Test
  public void attack_lostInTheFirstRound() {
    var target = moon(Map.of(UnitKind.PLASMA_TURRET, 200));
    flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), CARGO);

    var arrivalAt = events.runNext();

    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
    assertThat(body(target).getUnitsCount(UnitKind.PLASMA_TURRET)).isEqualTo(200);
    // 30 % of a small cargo.
    assertDebris(arrivalAt, arrivalAt, 600, 600);

    // Nobody is left to tell alice what happened.
    assertThat(report(alice)).extracting(SimplifiedCombatReport::getResult, SimplifiedCombatReport::getAttackersLoss,
            SimplifiedCombatReport::getDefendersLoss, SimplifiedCombatReport::getCombatReportId)
        .containsExactly(CombatResult.LOSS, 4000L, 0L, null);
    assertThat(report(bob).getResult()).isEqualTo(CombatResult.WIN);
    var report = combatReport(bob);
    assertThat(report.result()).isEqualTo(BattleResultDto.DEFENDERS_WIN);
    assertThat(report.rounds()).hasSize(1);
    for (var user : List.of(alice, bob)) {
      assertThat(mvc.get().uri("/reports/combat").param("body", "" + (user == alice ? home : target))
          .with(fixtures.signedIn(user)))
          .hasStatusOk()
          .bodyText().contains(user == alice ? "bob" : "alice");
    }
  }

  // The dome absorbs every shot of the small cargo, and has almost no weapons.
  @Test
  public void attack_draw() {
    var target = moon(Map.of(UnitKind.SMALL_SHIELD_DOME, 1));
    flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), CARGO);

    events.runNext();

    assertResources(body(target), 10000, 10000, 10000);
    assertThat(simplifiedCombatReportRepository.findAll()).extracting(SimplifiedCombatReport::getResult)
        .containsExactly(CombatResult.DRAW, CombatResult.DRAW);
    assertThat(combatReport(alice).rounds()).hasSize(6);
    assertThat(debrisFieldRepository.count()).isZero();

    events.runNext();

    assertThat(body(home).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(10);
  }

  @Test
  public void attack_destroysAFleet() {
    var target = moon(Map.of(UnitKind.SMALL_CARGO, 10));
    var createdAt = Fixtures.now();
    fixtures.inTransaction(() -> debrisFieldRepository.save(
        new DebrisField(new DebrisFieldKey(1, 1, 2), createdAt, createdAt, 100, 200)));
    flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), BATTLESHIPS);

    var arrivalAt = events.runNext();

    assertThat(body(target).getUnitsCount(UnitKind.SMALL_CARGO)).isZero();
    assertDebris(createdAt, arrivalAt, 6100, 6200);
    assertThat(report(alice)).extracting(SimplifiedCombatReport::getResult, SimplifiedCombatReport::getAttackersLoss,
            SimplifiedCombatReport::getDefendersLoss, SimplifiedCombatReport::getDebrisMetal,
            SimplifiedCombatReport::getDebrisCrystal, SimplifiedCombatReport::getMoonChance)
        .containsExactly(CombatResult.WIN, 0L, 40000L, 6000L, 6000L, 0.0);
    assertThat(mvc.get().uri("/combat-report").param("id", "" + report(alice).getCombatReportId()))
        .hasStatusOk()
        .bodyText().contains("alice", "bob", "Battleship", "Small Cargo");

    events.runNext();

    assertThat(body(home).getUnitsCount(UnitKind.BATTLESHIP)).isEqualTo(100);
  }

  @Test
  public void attack_defenseIsRebuilt() {
    var target = moon(Map.of(UnitKind.ROCKET_LAUNCHER, 100, UnitKind.ANTI_BALLISTIC_MISSILE, 5,
        UnitKind.INTERPLANETARY_MISSILE, 2));
    flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), Map.of(UnitKindDto.DEATH_STAR, 50));

    events.runNext();

    // 70 on average, with a standard deviation of 4.6.
    var units = body(target).getUnits();
    var rebuilt = units.get(UnitKind.ROCKET_LAUNCHER);
    assertThat(rebuilt).isBetween(40, 98);
    assertThat(report(alice).getResult()).isEqualTo(CombatResult.WIN);
    assertThat(report(alice).getDefendersLoss()).isEqualTo((100 - rebuilt) * 2000L);
    // Defense leaves no debris, and missiles take no part.
    assertThat(debrisFieldRepository.count()).isZero();
    assertThat(units).containsAllEntriesOf(Map.of(UnitKind.ANTI_BALLISTIC_MISSILE, 5,
        UnitKind.INTERPLANETARY_MISSILE, 2));
    assertThat(combatReport(alice).defenders().getFirst().unitGroups()).containsOnlyKeys(UnitKindDto.ROCKET_LAUNCHER);
  }

  @Test
  public void plunder_isLimitedByTheRoom() {
    var target = moon(Map.of());
    stock(target, 100000, 100000, 100000);
    // The probes take nothing.
    flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2),
        Map.of(UnitKindDto.SMALL_CARGO, 1, UnitKindDto.ESPIONAGE_PROBE, 100), 10, new ResourcesDto(0, 0, 2000), null);

    events.runNext();

    // The room is 3000: a third for metal, half of the rest for crystal, and the rest for deuterium.
    assertResources(flights.only().getResources(), 1000, 1000, 3000);
    assertResources(body(target), 99000, 99000, 99000);
    assertResources(report(alice).getPlunder(), 1000, 1000, 1000);
  }

  @Test
  public void plunder_withoutDeuterium() {
    var target = moon(Map.of());
    stock(target, 100000, 100000, 0);
    flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), CARGO);

    events.runNext();

    // 5000 / 3 and 3334 / 2, then half of the 1667 left for metal and half of the rest for crystal.
    assertResources(flights.only().getResources(), 1666 + 833, 1667 + 417, 0);
  }

  @Test
  public void party_sharesThePlunder() {
    var target = moon(Map.of());
    stock(target, 40000, 0, 0);
    var first = flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), CARGO);
    var party = party(first);
    var second = flights.send(carolsHome, MissionDto.ATTACK, moonAt(1, 1, 2), Map.of(UnitKindDto.LARGE_CARGO, 1), 10,
        NO_CARGO, party);

    events.runNext();

    // Half of the metal. The small cargo can't take its half of that, so the large one gets more.
    assertResources(flights.get(first.getId()).getResources(), 1666 + 1667, 0, 0);
    assertResources(flights.get(second.getId()).getResources(), 8333 + 8333, 0, 0);
    assertResources(body(target), 40000 - 19999, 0, 0);
    assertThat(partyRepository.count()).isZero();
    assertThat(simplifiedCombatReportRepository.findAll())
        .extracting(report -> report.getUser().getId(), SimplifiedCombatReport::getEnemyName,
            SimplifiedCombatReport::getResult)
        .containsExactlyInAnyOrder(tuple(alice, "bob", CombatResult.WIN), tuple(carol, "bob", CombatResult.WIN),
            tuple(bob, "alice", CombatResult.LOSS));
    assertThat(combatReport(carol).attackers()).extracting(CombatReportCombatantDto::userId)
        .containsExactly(alice, carol);

    // Each fleet flies home on its own.
    events.runNext();
    events.runNext();
    assertNothingFlies();
    assertThat(body(home).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(10);
    assertThat(body(carolsHome).getUnitsCount(UnitKind.LARGE_CARGO)).isEqualTo(1);
    assertResources(body(carolsHome).getResources(), 16666, 0, body(carolsHome).getResources().getDeuterium());
  }

  // There is less than the small cargo could take.
  @Test
  public void party_sharesEvenly() {
    var target = moon(Map.of());
    stock(target, 6000, 0, 0);
    var first = flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), CARGO);
    var second = flights.send(carolsHome, MissionDto.ATTACK, moonAt(1, 1, 2), Map.of(UnitKindDto.LARGE_CARGO, 1), 10,
        NO_CARGO, party(first));

    events.runNext();

    assertResources(flights.get(first.getId()).getResources(), 1500, 0, 0);
    assertResources(flights.get(second.getId()).getResources(), 1500, 0, 0);
  }

  @Test
  public void hold_fallsWithTheBody() {
    moon(Map.of());
    var hold = flights.send(carolsHome, MissionDto.HOLD, moonAt(1, 1, 2), CARGO);
    // At half speed the battleships arrive while the fleet holds.
    var attack = flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), BATTLESHIPS, 5, NO_CARGO, null);
    assertThat(events.runNext()).isEqualTo(hold.getArrivalAt());

    assertThat(events.runNext()).isEqualTo(attack.getArrivalAt());

    // Its event is gone as well.
    assertThat(flights.only().getId()).isEqualTo(attack.getId());
    assertThat(eventRepository.findAll()).extracting(Event::getParam).containsExactly(attack.getId());
    assertThat(report(carol)).extracting(SimplifiedCombatReport::getResult, SimplifiedCombatReport::getEnemyName,
        SimplifiedCombatReport::getDefendersLoss).containsExactly(CombatResult.LOSS, "alice", 4000L);
    assertThat(combatReport(alice).defenders()).extracting(CombatReportCombatantDto::userId)
        .containsExactly(bob, carol);
  }

  @Test
  public void hold_defendsTheBody() {
    var target = moon(Map.of());
    var hold = flights.send(carolsHome, MissionDto.HOLD, moonAt(1, 1, 2), BATTLESHIPS);
    // The battleships are faster than the small cargo.
    flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), CARGO);
    events.runNext();

    events.runNext();

    assertResources(body(target), 10000, 10000, 10000);
    assertThat(report(bob).getResult()).isEqualTo(CombatResult.WIN);
    assertThat(report(carol).getResult()).isEqualTo(CombatResult.WIN);
    assertThat(flights.only().getUnitsCount(UnitKind.BATTLESHIP)).isEqualTo(100);
    assertThat(events.runNext()).isEqualTo(hold.getHoldUntil());
    assertThat(events.runNext()).isEqualTo(hold.getReturnAt());
    assertThat(body(carolsHome).getUnitsCount(UnitKind.BATTLESHIP)).isEqualTo(100);
  }

  // Two small cargoes can't hurt each other. The holding one is enough to save the resources.
  @Test
  public void hold_draw() {
    var target = moon(Map.of());
    flights.send(carolsHome, MissionDto.HOLD, moonAt(1, 1, 2), CARGO);
    flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), CARGO, 9, NO_CARGO, null);
    events.runNext();

    events.runNext();

    assertThat(report(alice).getResult()).isEqualTo(CombatResult.DRAW);
    assertResources(body(target), 10000, 10000, 10000);
  }

  @Test
  public void hold_notThereYet() {
    moon(Map.of());
    var hold = flights.send(carolsHome, MissionDto.HOLD, moonAt(1, 1, 2), CARGO);
    var attack = flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), BATTLESHIPS);

    assertThat(events.runNext()).isEqualTo(attack.getArrivalAt());

    assertThat(flightRepository.existsById(hold.getId())).isTrue();
    assertThat(combatReport(alice).defenders()).extracting(CombatReportCombatantDto::userId).containsExactly(bob);
  }

  @Test
  public void attack_canCreateAMoon() {
    var planet = fixtures.planet(bob, 1, 1, 2);
    var moonAt = new Coordinates(1, 1, 2, CoordinatesKind.MOON);
    // 30 % of 112 battleships are worth 20 %, the most there is. So not every battle gives one, but sooner or later
    // one does: 200 in a row the same way won't happen.
    var given = true;
    for (var i = 0; given && i < 200; i++) {
      jdbcTemplate.update("delete from bodies where user_id = ? and kind = 1", bob);
      destroyBattleships(planet);
      given = report(alice).isMoonGiven();
    }
    assertThat(given).isFalse();
    Date arrivalAt = null;
    for (var i = 0; !given && i < 200; i++) {
      assertThat(bodyRepository.existsByCoordinates(moonAt)).isFalse();
      arrivalAt = destroyBattleships(planet);
      given = report(alice).isMoonGiven();
      assertThat(report(alice).getMoonChance()).isCloseTo(0.2, within(1e-6));
    }

    var moon = bodyRepository.findByCoordinates(moonAt).orElseThrow();
    assertThat(moon.getUser().getId()).isEqualTo(bob);
    assertThat(moon.getCreatedAt()).isEqualTo(arrivalAt);
    // 1000 * sqrt(10 to 20 + 3 * 20)
    assertThat(moon.getDiameter()).isBetween(8366, 8944);
    assertThat(mvc.get().uri("/overview").param("body", "" + moon.getId()).with(fixtures.signedIn(bob)))
        .hasStatusOk();

    // There is no second one.
    for (var i = 0; i < 10; i++) {
      destroyBattleships(planet);
      assertThat(report(alice).isMoonGiven()).isFalse();
    }
  }

  // The smaller the moon, the easier.
  @Test
  public void destroy_takesTheMoonAway() {
    var planet = fixtures.planet(bob, 1, 1, 2);
    var moon = fixtures.moon(bob, 1, 1, 2, body -> {
      body.setDiameter(1);
      body.setResources(new Resources(10000, 10000, 10000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 1));
    });
    fixtures.moon(bob, 1, 1, 4);
    // These are still flying when the moon is gone.
    var fromTheMoon = flights.send(moon, MissionDto.TRANSPORT, moonAt(1, 1, 4), CARGO, 1, NO_CARGO, null);
    var toTheMoon = flights.send(carolsHome, MissionDto.TRANSPORT, moonAt(1, 1, 2), CARGO, 1, NO_CARGO, null);
    var attack = flights.send(carolsHome, MissionDto.ATTACK, moonAt(1, 1, 2), CARGO, 1, NO_CARGO, null);
    var party = party(attack);
    var destroy = flights.send(home, MissionDto.DESTROY, moonAt(1, 1, 2),
        Map.of(UnitKindDto.DEATH_STAR, 10, UnitKindDto.SMALL_CARGO, 1));

    assertThat(events.runNext()).isEqualTo(destroy.getArrivalAt());

    assertThat(bodyRepository.existsById(moon)).isFalse();
    assertThat(flights.get(fromTheMoon.getId()).getStartBody().getId()).isEqualTo(planet);
    for (var flight : List.of(toTheMoon, attack, destroy)) {
      assertThat(flights.get(flight.getId()).getTargetBody().getId()).isEqualTo(planet);
      assertThat(flights.get(flight.getId()).getTargetCoordinates())
          .isEqualTo(new Coordinates(1, 1, 2, CoordinatesKind.PLANET));
    }
    var storedParty = partyRepository.findById(party).orElseThrow();
    assertThat(storedParty.getTargetBody().getId()).isEqualTo(planet);
    assertThat(storedParty.getTargetCoordinates()).isEqualTo(new Coordinates(1, 1, 2, CoordinatesKind.PLANET));
    var result = combatReport(alice).moonDestructionResult();
    assertThat(result.moonDestroyed()).isTrue();
    assertThat(result.moonDestructionChance()).isEqualTo(1);
    // The report still names the moon.
    assertThat(report(alice).getCoordinates()).isEqualTo(new Coordinates(1, 1, 2, CoordinatesKind.MOON));
    assertThat(mvc.get().uri("/combat-report").param("id", "" + report(alice).getCombatReportId())).hasStatusOk();

    // Everyone gets home.
    while (eventRepository.count() > 0) {
      events.runNext();
    }
    assertNothingFlies();
    assertThat(body(planet).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(1);
    assertThat(body(carolsHome).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(10);
    assertThat(body(home).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(10);
  }

  // The largest moon there can be stands, and costs the death stars every second time.
  @Test
  public void destroy_canCostTheDeathStars() {
    var moon = moon(Map.of());
    fixtures.planet(bob, 1, 1, 2);
    jdbcTemplate.update("update bodies set diameter = 10000 where id = ?", moon);

    var lost = false;
    for (var i = 0; !lost && i < 100; i++) {
      flights.send(home, MissionDto.DESTROY, moonAt(1, 1, 2),
          Map.of(UnitKindDto.DEATH_STAR, 2, UnitKindDto.SMALL_CARGO, 1));
      events.runNext();

      var result = combatReport(alice).moonDestructionResult();
      assertThat(result.moonDestructionChance()).isZero();
      assertThat(result.moonDestroyed()).isFalse();
      assertThat(result.deathStarsDestructionChance()).isEqualTo(0.5);
      lost = result.deathStarsDestroyed();
      assertThat(flights.only().getUnits()).containsAllEntriesOf(
          Map.of(UnitKind.DEATH_STAR, lost ? 0 : 2, UnitKind.SMALL_CARGO, 1));
      events.runNext();
    }

    assertThat(lost).isTrue();
    assertThat(bodyRepository.existsById(moon)).isTrue();
    assertThat(body(home).getUnits()).containsAllEntriesOf(
        Map.of(UnitKind.DEATH_STAR, 998, UnitKind.SMALL_CARGO, 10));
  }

  @Test
  public void destroy_needsAVictory() {
    var moon = moon(Map.of(UnitKind.SMALL_SHIELD_DOME, 1));
    fixtures.planet(bob, 1, 1, 2);
    jdbcTemplate.update("update bodies set diameter = 1 where id = ?", moon);
    flights.send(home, MissionDto.DESTROY, moonAt(1, 1, 2), CARGO);

    events.runNext();

    assertThat(report(alice).getResult()).isEqualTo(CombatResult.DRAW);
    assertThat(combatReport(alice).moonDestructionResult()).isNull();
    assertThat(bodyRepository.existsById(moon)).isTrue();
  }

  @Test
  public void attack_leavesTheMoonAlone() {
    var moon = moon(Map.of());
    fixtures.planet(bob, 1, 1, 2);
    jdbcTemplate.update("update bodies set diameter = 1 where id = ?", moon);
    flights.send(home, MissionDto.ATTACK, moonAt(1, 1, 2), Map.of(UnitKindDto.DEATH_STAR, 10));

    events.runNext();

    assertThat(combatReport(alice).moonDestructionResult()).isNull();
    assertThat(bodyRepository.existsById(moon)).isTrue();
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  // bob's moon, with 10000 of each resource.
  private long moon(Map<UnitKind, Integer> units) {
    return fixtures.moon(bob, 1, 1, 2, body -> {
      body.setResources(new Resources(10000, 10000, 10000));
      body.setUnits(units);
    });
  }

  private void stock(long body, double metal, double crystal, double deuterium) {
    jdbcTemplate.update("update bodies set metal = ?, crystal = ?, deuterium = ? where id = ?", metal, crystal,
        deuterium, body);
  }

  // Makes a party of the flight, which alice and carol may join.
  private long party(Flight flight) {
    var owner = flight.getStartUser().getId();
    fixtures.actAs(owner);
    var body = flight.getStartBody().getId();
    var party = partyService.create(body, flight.getId());
    partyService.invite(body, party, owner == alice ? "carol" : "alice");
    return party;
  }

  // Attacks the planet with death stars and lets them return. Returns the time of the battle.
  private Date destroyBattleships(long planet) {
    fixtures.inTransaction(() -> body(planet).setUnitsCount(UnitKind.BATTLESHIP, 112));
    simplifiedCombatReportRepository.deleteAll();
    flights.send(home, MissionDto.ATTACK, planetAt(1, 1, 2), Map.of(UnitKindDto.DEATH_STAR, 50));
    var arrivalAt = events.runNext();
    events.runNext();
    return arrivalAt;
  }

  // The user's latest report.
  private SimplifiedCombatReport report(long user) {
    return simplifiedCombatReportRepository.findAll().stream().filter(report -> report.getUser().getId() == user)
        .reduce((first, second) -> second).orElseThrow();
  }

  private CombatReportDto combatReport(long user) {
    return combatReportService.get(report(user).getCombatReportId());
  }

  private void assertDebris(Date createdAt, Date updatedAt, long metal, long crystal) {
    assertThat(debrisFieldRepository.findById(new DebrisFieldKey(1, 1, 2)).orElseThrow())
        .extracting(field -> field.getCreatedAt().toInstant(), field -> field.getUpdatedAt().toInstant(),
            DebrisField::getMetal, DebrisField::getCrystal)
        .containsExactly(createdAt.toInstant(), updatedAt.toInstant(), metal, crystal);
  }

  private void assertNothingFlies() {
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
  }
}
