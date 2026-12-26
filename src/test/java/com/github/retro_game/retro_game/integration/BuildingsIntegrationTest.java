package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.BuildingDto;
import com.github.retro_game.retro_game.dto.BuildingKindDto;
import com.github.retro_game.retro_game.dto.BuildingQueueEntryDto;
import com.github.retro_game.retro_game.dto.BuildingQueueErrorDto;
import com.github.retro_game.retro_game.dto.ResourcesDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.BuildingQueueAction;
import com.github.retro_game.retro_game.entity.BuildingQueueEntry;
import com.github.retro_game.retro_game.entity.Event;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.EventRepository;
import com.github.retro_game.retro_game.service.BuildingsService;
import com.github.retro_game.retro_game.service.DetailsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// The building queue from the player's request to the finished building.
public class BuildingsIntegrationTest extends IntegrationTest {
  // More than the storage holds, so nothing is produced and the resources are exact.
  private static final double RICH = 1e6;

  @Autowired
  private BuildingsService buildingsService;
  @Autowired
  private DetailsService detailsService;
  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private EventRepository eventRepository;

  private long alice;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice", user -> user.setTechnologies(Map.of(TechnologyKind.ENERGY_TECHNOLOGY, 12,
        TechnologyKind.COMPUTER_TECHNOLOGY, 10)));
  }

  @Test
  public void construct_fromThePage() {
    var planet = planet(Map.of());

    construct(planet, BuildingKindDto.METAL_MINE);

    assertResources(planet, RICH - 60, RICH - 15, RICH);
    assertThat(body(planet).getBuildingLevel(BuildingKind.METAL_MINE)).isZero();
    // 1.44 * (60 + 15)
    assertThat(runningTime(planet)).isEqualTo(Duration.ofSeconds(108));
    assertThat(mvc.get().uri("/buildings").param("body", "" + planet).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("data-timer=\"" + event().getAt().getTime() / 1000 + "\"")
        .contains("name=\"sequence-number\" type=\"hidden\" value=\"1\"");
    assertThat(mvc.get().uri("/overview").param("body", "" + planet).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("Metal Mine (1)");

    events.runNext();

    assertThat(body(planet).getBuildingLevel(BuildingKind.METAL_MINE)).isEqualTo(1);
    assertResources(planet, RICH - 60, RICH - 15, RICH);
    assertIdle(planet);
  }

  @Test
  public void queue_finishesWhenThePageSays() {
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 1));
    construct(planet, BuildingKindDto.ROBOTICS_FACTORY);
    construct(planet, BuildingKindDto.SHIPYARD);
    construct(planet, BuildingKindDto.METAL_MINE);
    // Only the running entry is paid for.
    assertResources(planet, RICH - 800, RICH - 240, RICH - 400);

    var queue = shownQueue(planet);
    // The shipyard needs the second level of the robotics factory.
    assertThat(queue)
        .extracting(BuildingQueueEntryDto::sequence, BuildingQueueEntryDto::levelFrom,
            BuildingQueueEntryDto::levelTo, BuildingQueueEntryDto::upMovable,
            BuildingQueueEntryDto::downMovable, BuildingQueueEntryDto::cancelable)
        .containsExactly(
            tuple(1, 1, 2, false, false, false),
            tuple(2, 0, 1, false, true, true),
            tuple(3, 0, 1, true, false, true));

    var roboticsFactoryAt = events.runNext();
    assertResources(planet, RICH - 1200, RICH - 440, RICH - 500);
    var shipyardAt = events.runNext();
    var metalMineAt = events.runNext();

    assertThat(queue).extracting(entry -> entry.finishAt().toInstant())
        .containsExactly(roboticsFactoryAt.toInstant(), shipyardAt.toInstant(), metalMineAt.toInstant());
    // The second level of the robotics factory speeds up what comes after it: 864 / 3 and 108 / 3.
    assertThat(shipyardAt.getTime() - roboticsFactoryAt.getTime()).isEqualTo(288_000);
    assertThat(metalMineAt.getTime() - shipyardAt.getTime()).isEqualTo(36_000);
    assertThat(body(planet).getBuildings()).containsAllEntriesOf(Map.of(BuildingKind.ROBOTICS_FACTORY, 2,
        BuildingKind.SHIPYARD, 1, BuildingKind.METAL_MINE, 1));
    assertResources(planet, RICH - 1260, RICH - 455, RICH - 500);
    assertIdle(planet);
  }

  @Test
  public void construction_producesAtTheOldLevelUntilItIsDone() {
    var planet = fixtures.planet(alice, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.METAL_MINE, 10, BuildingKind.SOLAR_PLANT, 20));
      body.setResources(new Resources(5000, 1000, 0));
    });
    construct(planet, BuildingKindDto.METAL_MINE);
    assertThat(runningTime(planet)).isEqualTo(Duration.ofSeconds(6225));
    var metal = body(planet).getResources().getMetal();

    var finishedAt = events.runNext();

    // An hour gives 20 + 30 * 10 * 1.1^10.
    assertThat(body(planet).getResources().getMetal()).isCloseTo(metal + 798 * 6225 / 3600.0, within(0.001));
    assertThat(body(planet).getUpdatedAt()).isEqualTo(finishedAt);
  }

  @Test
  public void construct_withNaniteFactories() {
    var planet = planet(Map.of(BuildingKind.NANITE_FACTORY, 2));
    construct(planet, BuildingKindDto.METAL_MINE);
    // Each level halves the time: 108 / 4.
    assertThat(runningTime(planet)).isEqualTo(Duration.ofSeconds(27));
  }

  @Test
  public void construct_refused() {
    var planet = planet(Map.of(BuildingKind.NANITE_FACTORY, 1, BuildingKind.DEUTERIUM_SYNTHESIZER, 4));
    assertRefused(planet, "construct", BuildingKindDto.FUSION_REACTOR, BuildingQueueErrorDto.REQUIREMENTS_NOT_MET);
    assertRefused(planet, "construct", BuildingKindDto.LUNAR_BASE, BuildingQueueErrorDto.REQUIREMENTS_NOT_MET);
    assertRefused(planet, "construct", BuildingKindDto.TERRAFORMER, BuildingQueueErrorDto.NOT_ENOUGH_ENERGY);

    var moon = fixtures.moon(alice, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.LUNAR_BASE, 6, BuildingKind.ROBOTICS_FACTORY, 10));
      body.setResources(new Resources(1e7, 1e7, 1e7));
    });
    assertRefused(moon, "construct", BuildingKindDto.METAL_MINE, BuildingQueueErrorDto.REQUIREMENTS_NOT_MET);
    // retro-game.allow-nanites-on-moons is off.
    assertRefused(moon, "construct", BuildingKindDto.NANITE_FACTORY, BuildingQueueErrorDto.REQUIREMENTS_NOT_MET);

    var poor = fixtures.planet(alice, 1, 1, 2);
    assertRefused(poor, "construct", BuildingKindDto.METAL_MINE, BuildingQueueErrorDto.NOT_ENOUGH_RESOURCES);

    var bob = fixtures.user("bob");
    var bobPlanet = fixtures.planet(bob, 1, 1, 3, body -> {
      body.setBuildings(Map.of(BuildingKind.DEUTERIUM_SYNTHESIZER, 5));
      body.setResources(new Resources(RICH, RICH, RICH));
    });
    // Without the energy technology.
    assertThat(request(bob, bobPlanet, "construct", BuildingKindDto.FUSION_REACTOR))
        .hasRedirectedUrl("/buildings?body=" + bobPlanet + "&error=REQUIREMENTS_NOT_MET");
  }

  @Test
  public void queue_full() {
    var planet = planet(Map.of());
    for (var i = 0; i < 10; i++) {
      construct(planet, BuildingKindDto.METAL_MINE);
    }
    assertRefused(planet, "construct", BuildingKindDto.CRYSTAL_MINE, BuildingQueueErrorDto.QUEUE_FULL);
    assertRefused(planet, "destroy", BuildingKindDto.METAL_MINE, BuildingQueueErrorDto.QUEUE_FULL);
  }

  @Test
  public void fields_countTheQueue() {
    // The planet has 163.
    var planet = planet(Map.of(BuildingKind.ALLIANCE_DEPOT, 162));
    construct(planet, BuildingKindDto.METAL_MINE);
    assertRefused(planet, "construct", BuildingKindDto.CRYSTAL_MINE, BuildingQueueErrorDto.NO_MORE_FREE_FIELDS);

    destroy(planet, BuildingKindDto.METAL_MINE);
    construct(planet, BuildingKindDto.CRYSTAL_MINE);

    // The crystal mine takes the field that the demolition frees.
    assertRefused(planet, "cancel", 2, BuildingQueueErrorDto.CANNOT_CANCEL);
    assertRefused(planet, "move-down", 2, BuildingQueueErrorDto.CANNOT_MOVE);
  }

  @Test
  public void fields_waitingDemolitionNeedsNone() {
    var planet = fullPlanet();
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);
    assertThat(shownQueue(planet)).extracting(BuildingQueueEntryDto::cancelable).containsExactly(true, true);

    act(planet, "cancel", 1);

    assertQueue(planet, BuildingKind.ROBOTICS_FACTORY);
  }

  @Test
  public void fields_waitingDemolitionFreesOne() {
    var planet = fullPlanet();
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);
    construct(planet, BuildingKindDto.METAL_MINE);
    construct(planet, BuildingKindDto.CRYSTAL_MINE);

    // One demolition makes room for one mine.
    assertRefused(planet, "cancel", 1, BuildingQueueErrorDto.CANNOT_CANCEL);
    act(planet, "cancel", 4);
    act(planet, "cancel", 1);
    assertRefused(planet, "cancel", 2, BuildingQueueErrorDto.CANNOT_CANCEL);

    events.runNext();
    events.runNext();

    assertThat(body(planet).getBuildings()).containsAllEntriesOf(Map.of(BuildingKind.ROBOTICS_FACTORY, 1,
        BuildingKind.METAL_MINE, 1));
    assertIdle(planet);
  }

  @Test
  public void fields_terraformerMakesRoom() {
    // Two of the 25 fields are free. A terraformer adds six.
    var planet = mediumPlanet(Map.of(BuildingKind.ALLIANCE_DEPOT, 7, BuildingKind.NANITE_FACTORY, 1,
        BuildingKind.SOLAR_PLANT, 15));
    construct(planet, BuildingKindDto.TERRAFORMER);
    construct(planet, BuildingKindDto.METAL_MINE);
    construct(planet, BuildingKindDto.CRYSTAL_MINE);
    construct(planet, BuildingKindDto.METAL_MINE);

    // The mines need its fields.
    assertRefused(planet, "cancel", 1, BuildingQueueErrorDto.CANNOT_CANCEL);
    // One mine can go first, but not both.
    act(planet, "move-down", 1);
    assertQueue(planet, BuildingKind.METAL_MINE, BuildingKind.TERRAFORMER, BuildingKind.CRYSTAL_MINE,
        BuildingKind.METAL_MINE);
    assertRefused(planet, "move-down", 2, BuildingQueueErrorDto.CANNOT_MOVE);
    assertRefused(planet, "cancel", 2, BuildingQueueErrorDto.CANNOT_CANCEL);
    // Without the first mine there is still the terraformer for the others.
    act(planet, "cancel", 1);

    for (var i = 0; i < 3; i++) {
      events.runNext();
    }

    assertThat(body(planet).getBuildings()).containsAllEntriesOf(Map.of(BuildingKind.TERRAFORMER, 1,
        BuildingKind.CRYSTAL_MINE, 1, BuildingKind.METAL_MINE, 1));
    assertIdle(planet);
  }

  @Test
  public void fields_lunarBaseMakesRoom() {
    // A moon has one field, and three more with each lunar base.
    var moon = fixtures.moon(alice, 1, 1, 1, body -> body.setResources(new Resources(RICH, RICH, RICH)));
    construct(moon, BuildingKindDto.LUNAR_BASE);
    for (var i = 0; i < 3; i++) {
      construct(moon, BuildingKindDto.ROBOTICS_FACTORY);
    }
    assertRefused(moon, "construct", BuildingKindDto.ROBOTICS_FACTORY, BuildingQueueErrorDto.NO_MORE_FREE_FIELDS);

    // There would be no field left for the lunar base.
    assertRefused(moon, "move-down", 1, BuildingQueueErrorDto.CANNOT_MOVE);
    assertRefused(moon, "cancel", 1, BuildingQueueErrorDto.CANNOT_CANCEL);

    // A lunar base further back makes room for those behind it.
    var otherMoon = fixtures.moon(alice, 1, 1, 2, body -> {
      body.setBuildings(Map.of(BuildingKind.LUNAR_BASE, 1));
      body.setResources(new Resources(RICH, RICH, RICH));
    });
    for (var kind : List.of(BuildingKindDto.ROBOTICS_FACTORY, BuildingKindDto.ROBOTICS_FACTORY,
        BuildingKindDto.LUNAR_BASE, BuildingKindDto.ROBOTICS_FACTORY, BuildingKindDto.ROBOTICS_FACTORY)) {
      construct(otherMoon, kind);
    }
    act(otherMoon, "cancel", 1);
  }

  @Test
  public void finishedEntry_dropsThoseThatNeedADroppedTerraformer() {
    // Two of the 25 fields are free.
    var planet = mediumPlanet(Map.of(BuildingKind.ALLIANCE_DEPOT, 22, BuildingKind.NANITE_FACTORY, 1));
    construct(planet, BuildingKindDto.METAL_MINE);
    construct(planet, BuildingKindDto.TERRAFORMER);
    construct(planet, BuildingKindDto.CRYSTAL_MINE);
    construct(planet, BuildingKindDto.SOLAR_PLANT);

    events.runNext();
    // There is no energy for the terraformer.
    assertQueue(planet, BuildingKind.CRYSTAL_MINE, BuildingKind.SOLAR_PLANT);
    events.runNext();

    assertThat(body(planet).getBuildings()).containsAllEntriesOf(Map.of(BuildingKind.METAL_MINE, 1,
        BuildingKind.CRYSTAL_MINE, 1, BuildingKind.SOLAR_PLANT, 0));
    assertIdle(planet);
  }

  @Test
  public void destroy_costsTheLevelBelow() {
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 2));
    fixtures.actAs(alice);
    var details = detailsService.getBuildingDetails(planet, BuildingKindDto.ROBOTICS_FACTORY);
    assertThat(details.getDestructionCost()).usingRecursiveComparison().isEqualTo(new ResourcesDto(400, 120, 200));
    assertThat(details.getDestructionTime()).isEqualTo(249);

    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);

    assertResources(planet, RICH - 400, RICH - 120, RICH - 200);
    // 748 / 3
    assertThat(runningTime(planet)).isEqualTo(Duration.ofSeconds(249));

    events.runNext();

    assertThat(body(planet).getBuildingLevel(BuildingKind.ROBOTICS_FACTORY)).isEqualTo(1);
    assertIdle(planet);
  }

  @Test
  public void destroy_finishesWhenThePageSays() {
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 3, BuildingKind.METAL_MINE, 2));
    destroy(planet, BuildingKindDto.METAL_MINE);
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);
    assertThat(mvc.get().uri("/overview").param("body", "" + planet).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("Metal Mine (1)");

    var queue = shownQueue(planet);
    var metalMineAt = events.runNext();
    assertResources(planet, RICH - 60 - 800, RICH - 15 - 240, RICH - 400);
    var roboticsFactoryAt = events.runNext();

    assertThat(queue).extracting(entry -> entry.finishAt().toInstant())
        .containsExactly(metalMineAt.toInstant(), roboticsFactoryAt.toInstant());
    assertIdle(planet);
  }

  @Test
  public void destroy_startsWithoutTheRequirements() {
    // The shipyard needs the second level of the robotics factory, but only to be built.
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 2, BuildingKind.SHIPYARD, 1));
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);
    destroy(planet, BuildingKindDto.SHIPYARD);
    events.runNext();
    assertQueue(planet, BuildingKind.SHIPYARD);

    // So the robotics factory can be cancelled before the demolition.
    act(planet, "cancel", 2);
    construct(planet, BuildingKindDto.ROBOTICS_FACTORY);
    destroy(planet, BuildingKindDto.SHIPYARD);
    assertThat(shownQueue(planet)).extracting(BuildingQueueEntryDto::cancelable).containsExactly(true, true);
    act(planet, "cancel", 1);

    events.runNext();

    assertThat(body(planet).getBuildings()).containsAllEntriesOf(Map.of(BuildingKind.ROBOTICS_FACTORY, 1,
        BuildingKind.SHIPYARD, 0));
    assertIdle(planet);
  }

  @Test
  public void destroy_startsWithoutTheTechnologies() {
    // Alice lacks the hyperspace technology.
    var moon = fixtures.moon(alice, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.LUNAR_BASE, 2, BuildingKind.JUMP_GATE, 1));
      body.setResources(new Resources(1e7, 1e7, 1e7));
    });
    construct(moon, BuildingKindDto.ROBOTICS_FACTORY);
    destroy(moon, BuildingKindDto.JUMP_GATE);
    assertThat(shownQueue(moon).getFirst().cancelable()).isTrue();

    act(moon, "move-down", 1);
    assertQueue(moon, BuildingKind.JUMP_GATE, BuildingKind.ROBOTICS_FACTORY);
    act(moon, "move-up", 2);
    act(moon, "cancel", 1);
    assertQueue(moon, BuildingKind.JUMP_GATE);
  }

  @Test
  public void destroy_whatIsStillBeingBuilt() {
    var planet = planet(Map.of());
    construct(planet, BuildingKindDto.METAL_MINE);
    destroy(planet, BuildingKindDto.METAL_MINE);

    // There is nothing to destroy before the mine is built.
    assertThat(shownQueue(planet))
        .extracting(BuildingQueueEntryDto::levelFrom, BuildingQueueEntryDto::levelTo,
            BuildingQueueEntryDto::upMovable, BuildingQueueEntryDto::downMovable, BuildingQueueEntryDto::cancelable)
        .containsExactly(tuple(0, 1, false, false, false), tuple(1, 0, false, false, true));
    assertRefused(planet, "move-down", 1, BuildingQueueErrorDto.CANNOT_MOVE);
    assertRefused(planet, "cancel", 1, BuildingQueueErrorDto.CANNOT_CANCEL);

    events.runNext();
    events.runNext();

    assertThat(body(planet).getBuildingLevel(BuildingKind.METAL_MINE)).isZero();
    assertIdle(planet);
  }

  @Test
  public void destroy_refused() {
    var planet = planet(Map.of(BuildingKind.TERRAFORMER, 1, BuildingKind.METAL_MINE, 1));
    assertRefused(planet, "destroy", BuildingKindDto.TERRAFORMER, BuildingQueueErrorDto.WRONG_BUILDING_KIND);
    assertRefused(planet, "destroy", BuildingKindDto.CRYSTAL_MINE, BuildingQueueErrorDto.BUILDING_ALREADY_DESTROYED);

    destroy(planet, BuildingKindDto.METAL_MINE);
    assertRefused(planet, "destroy", BuildingKindDto.METAL_MINE, BuildingQueueErrorDto.BUILDING_ALREADY_DESTROYED);

    var poor = fixtures.planet(alice, 1, 1, 2, body -> body.setBuildings(Map.of(BuildingKind.ROBOTICS_FACTORY, 2)));
    assertRefused(poor, "destroy", BuildingKindDto.ROBOTICS_FACTORY, BuildingQueueErrorDto.NOT_ENOUGH_RESOURCES);
  }

  @Test
  public void cancel_refundsWhatWasPaid() {
    var planet = planet(Map.of());
    construct(planet, BuildingKindDto.METAL_MINE);
    construct(planet, BuildingKindDto.CRYSTAL_MINE);
    construct(planet, BuildingKindDto.SOLAR_PLANT);
    var event = event();

    // A waiting entry wasn't paid for.
    act(planet, "cancel", 2);
    assertThat(body(planet).getBuildingQueue()).containsExactly(
        Map.entry(1, construction(BuildingKind.METAL_MINE)), Map.entry(3, construction(BuildingKind.SOLAR_PLANT)));
    assertResources(planet, RICH - 60, RICH - 15, RICH);
    assertThat(event()).usingRecursiveComparison().isEqualTo(event);

    // The next entry starts in place of the running one.
    act(planet, "cancel", 1);
    assertThat(body(planet).getBuildingQueue()).containsExactly(
        Map.entry(3, construction(BuildingKind.SOLAR_PLANT)));
    assertResources(planet, RICH - 75, RICH - 30, RICH);
    assertThat(runningTime(planet)).isEqualTo(Duration.ofSeconds(151));

    act(planet, "cancel", 3);
    assertResources(planet, RICH, RICH, RICH);
    assertIdle(planet);
  }

  @Test
  public void move_swapsTwoEntries() {
    var planet = planet(Map.of());
    construct(planet, BuildingKindDto.METAL_MINE);
    construct(planet, BuildingKindDto.CRYSTAL_MINE);
    construct(planet, BuildingKindDto.SOLAR_PLANT);
    var event = event();

    act(planet, "move-up", 3);
    assertQueue(planet, BuildingKind.METAL_MINE, BuildingKind.SOLAR_PLANT, BuildingKind.CRYSTAL_MINE);
    assertThat(event()).usingRecursiveComparison().isEqualTo(event);
    assertResources(planet, RICH - 60, RICH - 15, RICH);

    // The solar plant starts, and the metal mine gets its resources back.
    act(planet, "move-down", 1);
    assertQueue(planet, BuildingKind.SOLAR_PLANT, BuildingKind.METAL_MINE, BuildingKind.CRYSTAL_MINE);
    assertThat(runningTime(planet)).isEqualTo(Duration.ofSeconds(151));
    assertResources(planet, RICH - 75, RICH - 30, RICH);

    act(planet, "move-up", 2);
    assertQueue(planet, BuildingKind.METAL_MINE, BuildingKind.SOLAR_PLANT, BuildingKind.CRYSTAL_MINE);
    assertThat(runningTime(planet)).isEqualTo(Duration.ofSeconds(108));
    assertResources(planet, RICH - 60, RICH - 15, RICH);
  }

  @Test
  public void cancelAndMove_demolitions() {
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 3, BuildingKind.METAL_MINE, 2));
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);
    destroy(planet, BuildingKindDto.METAL_MINE);
    assertResources(planet, RICH - 800, RICH - 240, RICH - 400);

    act(planet, "move-down", 1);
    assertQueue(planet, BuildingKind.METAL_MINE, BuildingKind.ROBOTICS_FACTORY);
    assertResources(planet, RICH - 60, RICH - 15, RICH);

    act(planet, "cancel", 1);
    assertQueue(planet, BuildingKind.ROBOTICS_FACTORY);
    assertResources(planet, RICH - 800, RICH - 240, RICH - 400);

    act(planet, "cancel", 2);
    assertResources(planet, RICH, RICH, RICH);
    assertIdle(planet);
  }

  @Test
  public void cancelAndMove_refundPaysForTheNext() {
    // Enough for either mine, but not for both.
    var planet = fixtures.planet(alice, 1, 1, 1, body -> body.setResources(new Resources(60, 24, 0)));
    construct(planet, BuildingKindDto.METAL_MINE);
    construct(planet, BuildingKindDto.CRYSTAL_MINE);
    assertNextCanStart(planet);

    act(planet, "move-down", 1);
    assertQueue(planet, BuildingKind.CRYSTAL_MINE, BuildingKind.METAL_MINE);
    act(planet, "cancel", 1);
    assertQueue(planet, BuildingKind.METAL_MINE);
  }

  @Test
  public void move_nextHasItsEnergy() {
    // The terraformer needs 1000 energy.
    var planet = planet(Map.of(BuildingKind.NANITE_FACTORY, 1, BuildingKind.SOLAR_PLANT, 15));
    construct(planet, BuildingKindDto.METAL_MINE);
    construct(planet, BuildingKindDto.TERRAFORMER);
    assertNextCanStart(planet);

    act(planet, "move-down", 1);
    assertQueue(planet, BuildingKind.TERRAFORMER, BuildingKind.METAL_MINE);
  }

  @Test
  public void cancelAndMove_refused() {
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 1));
    construct(planet, BuildingKindDto.ROBOTICS_FACTORY);
    construct(planet, BuildingKindDto.SHIPYARD);
    // The shipyard needs the robotics factory before it.
    assertRefused(planet, "cancel", 1, BuildingQueueErrorDto.CANNOT_CANCEL);
    assertRefused(planet, "move-down", 1, BuildingQueueErrorDto.CANNOT_MOVE);
    assertRefused(planet, "move-up", 2, BuildingQueueErrorDto.CANNOT_MOVE);
    // The first and the last.
    assertRefused(planet, "move-up", 1, BuildingQueueErrorDto.CANNOT_MOVE);
    assertRefused(planet, "move-down", 2, BuildingQueueErrorDto.CANNOT_MOVE);
    for (var action : List.of("cancel", "move-up", "move-down")) {
      assertRefused(planet, action, 3, BuildingQueueErrorDto.NO_SUCH_QUEUE_ENTRY);
    }

    // The refund doesn't pay for the next entry.
    var poor = fixtures.planet(alice, 1, 1, 2, body -> body.setResources(new Resources(60, 15, 0)));
    construct(poor, BuildingKindDto.METAL_MINE);
    construct(poor, BuildingKindDto.ROBOTICS_FACTORY);
    assertRefused(poor, "cancel", 1, BuildingQueueErrorDto.NOT_ENOUGH_RESOURCES);
    assertRefused(poor, "move-down", 1, BuildingQueueErrorDto.NOT_ENOUGH_RESOURCES);
  }

  @Test
  public void cancelAndMove_nextCannotStart() {
    var planet = planet(Map.of(BuildingKind.NANITE_FACTORY, 1));
    construct(planet, BuildingKindDto.METAL_MINE);
    construct(planet, BuildingKindDto.TERRAFORMER);
    assertNextCannotStart(planet, BuildingQueueErrorDto.NOT_ENOUGH_ENERGY);

    // Alice lacks the hyperspace technology.
    var moon = fixtures.moon(alice, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.LUNAR_BASE, 1));
      body.setResources(new Resources(1e7, 1e7, 1e7));
    });
    construct(moon, BuildingKindDto.ROBOTICS_FACTORY);
    construct(moon, BuildingKindDto.JUMP_GATE);
    assertNextCannotStart(moon, BuildingQueueErrorDto.REQUIREMENTS_NOT_MET);
  }

  @Test
  public void move_refusedForARequirementOfTheFirst() {
    // The shipyard needs both levels of the robotics factory.
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 2));
    construct(planet, BuildingKindDto.SHIPYARD);
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);

    assertRefused(planet, "move-down", 1, BuildingQueueErrorDto.CANNOT_MOVE);
  }

  @Test
  public void cancel_firstOfTwoLevels() {
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 1));
    construct(planet, BuildingKindDto.ROBOTICS_FACTORY);
    construct(planet, BuildingKindDto.ROBOTICS_FACTORY);
    construct(planet, BuildingKindDto.SHIPYARD);

    act(planet, "cancel", 1);

    // What was the third level is the second now, which the shipyard needs.
    assertThat(shownQueue(planet)).extracting(BuildingQueueEntryDto::sequence, BuildingQueueEntryDto::levelTo)
        .containsExactly(tuple(2, 2), tuple(3, 1));
    assertResources(planet, RICH - 800, RICH - 240, RICH - 400);
    assertRefused(planet, "cancel", 2, BuildingQueueErrorDto.CANNOT_CANCEL);
  }

  @Test
  public void finishedEntry_dropsADemolitionOfNothing() {
    // Enough for the solar plant and the metal mine, but not for the robotics factory.
    var planet = fixtures.planet(alice, 1, 1, 1, body -> body.setResources(new Resources(135, 45, 0)));
    construct(planet, BuildingKindDto.SOLAR_PLANT);
    construct(planet, BuildingKindDto.ROBOTICS_FACTORY);
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);
    construct(planet, BuildingKindDto.METAL_MINE);

    events.runNext();

    assertThat(body(planet).getBuildingQueue()).containsExactly(Map.entry(4, construction(BuildingKind.METAL_MINE)));
  }

  @Test
  public void finishedEntry_dropsThoseThatCannotStart() {
    var bob = fixtures.user("bob");
    var planet = fixtures.planet(bob, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.DEUTERIUM_SYNTHESIZER, 5));
      body.setResources(new Resources(2000, 2000, 190));
    });
    // The fusion reactor lacks the energy technology, which counts only when it starts. The research lab costs
    // 200 deuterium.
    for (var kind : List.of(BuildingKindDto.METAL_MINE, BuildingKindDto.FUSION_REACTOR, BuildingKindDto.RESEARCH_LAB,
        BuildingKindDto.CRYSTAL_MINE)) {
      assertThat(request(bob, planet, "construct", kind)).hasRedirectedUrl("/buildings?body=" + planet);
    }

    var finishedAt = events.runNext();

    assertThat(body(planet).getBuildingQueue()).containsExactly(
        Map.entry(4, construction(BuildingKind.CRYSTAL_MINE)));
    // 1.44 * (48 + 24)
    assertThat(Duration.between(finishedAt.toInstant(), event().getAt().toInstant()))
        .isEqualTo(Duration.ofSeconds(103));
    assertThat(body(planet).getResources().getDeuterium()).isEqualTo(190);
  }

  // The page offers a construction exactly when a request for it is accepted.
  @Test
  public void page_offersWhatIsAccepted() {
    var rich = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 10, BuildingKind.NANITE_FACTORY, 1));
    assertOffersWhatIsAccepted(rich);
    construct(rich, BuildingKindDto.METAL_MINE);
    assertOffersWhatIsAccepted(rich);
    for (var i = 0; i < 9; i++) {
      construct(rich, BuildingKindDto.METAL_MINE);
    }
    assertOffersWhatIsAccepted(rich);

    assertOffersWhatIsAccepted(fullPlanet());
    // Enough for a metal mine, but not for a crystal mine.
    assertOffersWhatIsAccepted(
        fixtures.planet(alice, 1, 1, 3, body -> body.setResources(new Resources(60, 20, 0))));
    assertOffersWhatIsAccepted(fixtures.moon(alice, 1, 1, 3, body -> {
      body.setBuildings(Map.of(BuildingKind.LUNAR_BASE, 1));
      body.setResources(new Resources(1e7, 1e7, 1e7));
    }));
  }

  // The details page has the only button for a demolition.
  @Test
  public void detailsPage_offersWhatIsAccepted() {
    var levels = Map.of(BuildingKind.ROBOTICS_FACTORY, 2, BuildingKind.METAL_MINE, 1, BuildingKind.TERRAFORMER, 1);
    var rich = planet(levels);
    assertOffersAcceptedDemolitions(rich);
    destroy(rich, BuildingKindDto.METAL_MINE);
    assertOffersAcceptedDemolitions(rich);
    for (var i = 0; i < 9; i++) {
      construct(rich, BuildingKindDto.METAL_MINE);
    }
    assertOffersAcceptedDemolitions(rich);

    // Enough for the metal mine, but not for the robotics factory.
    var poor = fixtures.planet(alice, 1, 1, 2, body -> {
      body.setBuildings(levels);
      body.setResources(new Resources(60, 15, 0));
    });
    assertOffersAcceptedDemolitions(poor);
    // Behind a running entry the resources don't matter yet.
    destroy(poor, BuildingKindDto.METAL_MINE);
    assertOffersAcceptedDemolitions(poor);
  }

  @Test
  public void detailsPage_countsTheQueueInTheDemolitionTime() {
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 1, BuildingKind.METAL_MINE, 2));
    construct(planet, BuildingKindDto.ROBOTICS_FACTORY);
    fixtures.actAs(alice);
    // 108 / 3, with the second level of the robotics factory.
    assertThat(detailsService.getBuildingDetails(planet, BuildingKindDto.METAL_MINE).getDestructionTime())
        .isEqualTo(36);

    destroy(planet, BuildingKindDto.METAL_MINE);
    var roboticsFactoryAt = events.runNext();
    var metalMineAt = events.runNext();
    assertThat(Duration.between(roboticsFactoryAt.toInstant(), metalMineAt.toInstant()))
        .isEqualTo(Duration.ofSeconds(36));

    // 108 / 11 / 2, with the nanite factory.
    var other = fixtures.planet(alice, 1, 1, 2, body -> {
      body.setBuildings(Map.of(BuildingKind.ROBOTICS_FACTORY, 10, BuildingKind.METAL_MINE, 2));
      body.setResources(new Resources(RICH, RICH, RICH));
    });
    construct(other, BuildingKindDto.NANITE_FACTORY);
    fixtures.actAs(alice);
    assertThat(detailsService.getBuildingDetails(other, BuildingKindDto.METAL_MINE).getDestructionTime())
        .isEqualTo(4);
  }

  @Test
  public void page_countsTheQueueInCostAndTime() {
    var planet = planet(Map.of());
    construct(planet, BuildingKindDto.ROBOTICS_FACTORY);

    fixtures.actAs(alice);
    // The second level, built with the first: 1.44 * (800 + 240) / 2.
    assertThat(buildingsService.getBuildingsAndQueuePair(planet).buildings())
        .filteredOn(building -> building.kind() == BuildingKindDto.ROBOTICS_FACTORY)
        .extracting(BuildingDto::currentLevel, BuildingDto::futureLevel, building -> building.cost().getMetal(),
            BuildingDto::constructionTime)
        .containsExactly(tuple(0, 1, 800.0, 748L));
  }

  @Test
  public void empirePage_countsTheQueue() {
    var planet = planet(Map.of(BuildingKind.ROBOTICS_FACTORY, 7));
    construct(planet, BuildingKindDto.ROBOTICS_FACTORY);
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);
    destroy(planet, BuildingKindDto.ROBOTICS_FACTORY);

    assertThat(mvc.get().uri("/empire").param("body", "" + planet).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("7 → 6");
  }

  @Test
  public void errors_haveAMessage() {
    var planet = planet(Map.of());
    for (var error : BuildingQueueErrorDto.values()) {
      assertThat(mvc.get().uri("/buildings").param("body", "" + planet).param("error", error.name())
          .with(fixtures.signedIn(alice)))
          .hasStatusOk()
          .bodyText().contains("<td class=\"error\">").doesNotContain("??");
    }
  }

  private long planet(Map<BuildingKind, Integer> buildings) {
    return fixtures.planet(alice, 1, 1, 1, body -> {
      body.setBuildings(buildings);
      body.setResources(new Resources(RICH, RICH, RICH));
    });
  }

  // It has 25 fields.
  private long mediumPlanet(Map<BuildingKind, Integer> buildings) {
    return fixtures.planet(alice, 1, 1, 1, body -> {
      body.setDiameter(5000);
      body.setBuildings(buildings);
      body.setResources(new Resources(RICH, RICH, RICH));
    });
  }

  // A small planet with all of its 16 fields used.
  private long fullPlanet() {
    return fixtures.planet(alice, 1, 1, 2, body -> {
      body.setDiameter(4000);
      body.setBuildings(Map.of(BuildingKind.ALLIANCE_DEPOT, 14, BuildingKind.ROBOTICS_FACTORY, 2));
      body.setResources(new Resources(RICH, RICH, RICH));
    });
  }

  private void construct(long body, BuildingKindDto kind) {
    act(body, "construct", kind);
  }

  private void destroy(long body, BuildingKindDto kind) {
    act(body, "destroy", kind);
  }

  // The argument is a kind or a sequence number.
  private void act(long body, String action, Object argument) {
    assertThat(request(alice, body, action, argument)).hasRedirectedUrl("/buildings?body=" + body);
  }

  private void assertRefused(long bodyId, String action, Object argument, BuildingQueueErrorDto error) {
    var body = body(bodyId);
    var eventsBefore = eventRepository.findAll();

    assertThat(request(alice, bodyId, action, argument))
        .hasRedirectedUrl("/buildings?body=" + bodyId + "&error=" + error);

    assertThat(body(bodyId).getBuildingQueue()).isEqualTo(body.getBuildingQueue());
    assertThat(body(bodyId).getResources()).usingRecursiveComparison().isEqualTo(body.getResources());
    assertThat(eventRepository.findAll()).usingRecursiveComparison().isEqualTo(eventsBefore);
  }

  // The second entry can't take the place of the first.
  private void assertNextCannotStart(long body, BuildingQueueErrorDto error) {
    assertThat(shownQueue(body).getFirst())
        .extracting(BuildingQueueEntryDto::downMovable, BuildingQueueEntryDto::cancelable)
        .containsExactly(false, false);
    assertRefused(body, "cancel", 1, error);
    assertRefused(body, "move-down", 1, error);
  }

  // The second entry can take the place of the first.
  private void assertNextCanStart(long body) {
    assertThat(shownQueue(body).getFirst())
        .extracting(BuildingQueueEntryDto::downMovable, BuildingQueueEntryDto::cancelable)
        .containsExactly(true, true);
  }

  private void assertOffersWhatIsAccepted(long body) {
    fixtures.actAs(alice);
    var offered = buildingsService.getBuildingsAndQueuePair(body).buildings().stream()
        .filter(BuildingDto::canConstructNow).map(BuildingDto::kind).toList();
    var accepted = new ArrayList<BuildingKindDto>();
    for (var kind : BuildingKindDto.values()) {
      if ("/buildings?body=%d".formatted(body)
          .equals(request(alice, body, "construct", kind).getResponse().getRedirectedUrl())) {
        accepted.add(kind);
        act(body, "cancel", body(body).getBuildingQueue().lastKey());
      }
    }
    assertThat(offered).containsExactlyInAnyOrderElementsOf(accepted);
  }

  private void assertOffersAcceptedDemolitions(long body) {
    for (var kind : BuildingKindDto.values()) {
      assertThat(mvc.get().uri("/details/building").param("body", "" + body).param("kind", "" + kind)
          .with(fixtures.signedIn(alice)))
          .as("%s", kind).hasStatusOk();
      fixtures.actAs(alice);
      var offered = detailsService.getBuildingDetails(body, kind).isCanDestroyNow();
      var accepted = "/buildings?body=%d".formatted(body)
          .equals(request(alice, body, "destroy", kind).getResponse().getRedirectedUrl());
      assertThat(offered).as("%s", kind).isEqualTo(accepted);
      if (accepted) {
        act(body, "cancel", body(body).getBuildingQueue().lastKey());
      }
    }
  }

  private MvcTestResult request(long userId, long body, String action, Object argument) {
    return mvc.post().uri("/buildings/" + action).param("body", "" + body)
        .param(argument instanceof BuildingKindDto ? "kind" : "sequence-number", "" + argument)
        .with(fixtures.signedIn(userId)).with(csrf()).exchange();
  }

  private List<BuildingQueueEntryDto> shownQueue(long body) {
    fixtures.actAs(alice);
    return buildingsService.getBuildingsAndQueuePair(body).queue();
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  // The only event.
  private Event event() {
    assertThat(eventRepository.count()).isEqualTo(1);
    return eventRepository.findAll().getFirst();
  }

  // From the last change of the queue to the end of the running entry.
  private Duration runningTime(long body) {
    return Duration.between(body(body).getUpdatedAt().toInstant(), event().getAt().toInstant());
  }

  private void assertResources(long body, double metal, double crystal, double deuterium) {
    assertThat(body(body).getResources()).usingRecursiveComparison()
        .isEqualTo(new Resources(metal, crystal, deuterium));
  }

  private void assertQueue(long body, BuildingKind... kinds) {
    assertThat(body(body).getBuildingQueue().values()).extracting(BuildingQueueEntry::kind).containsExactly(kinds);
  }

  private void assertIdle(long body) {
    assertThat(body(body).getBuildingQueue()).isEmpty();
    assertThat(eventRepository.count()).isZero();
  }

  private static BuildingQueueEntry construction(BuildingKind kind) {
    return new BuildingQueueEntry(kind, BuildingQueueAction.CONSTRUCT);
  }
}
