package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.BodySettingsErrorDto;
import com.github.retro_game.retro_game.dto.TechnologyDto;
import com.github.retro_game.retro_game.dto.TechnologyKindDto;
import com.github.retro_game.retro_game.dto.TechnologyQueueEntryDto;
import com.github.retro_game.retro_game.dto.TechnologyQueueErrorDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.Event;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.TechnologyQueueEntry;
import com.github.retro_game.retro_game.entity.User;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.EventRepository;
import com.github.retro_game.retro_game.repository.UserRepository;
import com.github.retro_game.retro_game.service.TechnologyService;
import com.github.retro_game.retro_game.service.impl.BodyServiceInternal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// The research queue from the player's request to the finished technology. A user has one queue for all planets, and
// each entry is paid for by the planet that researches it.
public class TechnologiesIntegrationTest extends IntegrationTest {
  // More than the storage holds, so nothing is produced and the resources are exact.
  private static final double RICH = 1e6;

  @Autowired
  private TechnologyService technologyService;
  @Autowired
  private BodyServiceInternal bodyServiceInternal;
  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private EventRepository eventRepository;
  @Autowired
  private UserRepository userRepository;

  private long alice;
  private long home;
  private long colony;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice");
    home = planet(1, 2, RICH);
    colony = planet(2, 3, RICH);
  }

  @Test
  public void research_fromThePage() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);

    assertResources(home, RICH, RICH - 800, RICH - 400);
    // 3.6 * 800 / (1 + 2)
    assertThat(runningTime(home)).isEqualTo(Duration.ofSeconds(960));
    assertThat(mvc.get().uri("/technologies").param("body", "" + home).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("data-timer=\"" + event().getAt().getTime() / 1000 + "\"")
        .contains("name=\"sequence-number\" type=\"hidden\" value=\"1\"");

    events.runNext();

    assertThat(user().getTechnologyLevel(TechnologyKind.ENERGY_TECHNOLOGY)).isEqualTo(1);
    assertResources(home, RICH, RICH - 800, RICH - 400);
    assertIdle();
  }

  @Test
  public void queue_finishesWhenThePageSays() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(home, TechnologyKindDto.IMPULSE_DRIVE);
    research(colony, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    // Only the running entry is paid for.
    assertResources(home, RICH, RICH - 800, RICH - 400);
    assertResources(colony, RICH, RICH, RICH);

    var queue = shownQueue();
    // The impulse drive needs the energy technology.
    assertThat(queue)
        .extracting(TechnologyQueueEntryDto::sequence, TechnologyQueueEntryDto::level, TechnologyQueueEntryDto::bodyId,
            TechnologyQueueEntryDto::upMovable, TechnologyQueueEntryDto::downMovable,
            TechnologyQueueEntryDto::cancelable)
        .containsExactly(
            tuple(1, 1, home, false, false, false),
            tuple(2, 1, home, false, true, true),
            tuple(3, 1, colony, true, true, true),
            tuple(4, 2, home, true, false, true));

    var energyAt = events.runNext();
    assertResources(home, RICH - 2000, RICH - 4800, RICH - 1000);
    var impulseAt = events.runNext();
    assertResources(colony, RICH, RICH - 400, RICH - 600);
    var computerAt = events.runNext();
    assertResources(home, RICH - 2000, RICH - 6400, RICH - 1800);
    var secondEnergyAt = events.runNext();

    assertThat(queue).extracting(entry -> entry.finishAt().toInstant())
        .containsExactly(energyAt.toInstant(), impulseAt.toInstant(), computerAt.toInstant(),
            secondEnergyAt.toInstant());
    // 3.6 * 6000 / (1 + 2) and 3.6 * 400 / (1 + 3)
    assertThat(impulseAt.getTime() - energyAt.getTime()).isEqualTo(7_200_000);
    assertThat(computerAt.getTime() - impulseAt.getTime()).isEqualTo(360_000);
    assertThat(user().getTechnologies()).containsAllEntriesOf(Map.of(TechnologyKind.ENERGY_TECHNOLOGY, 2,
        TechnologyKind.IMPULSE_DRIVE, 1, TechnologyKind.COMPUTER_TECHNOLOGY, 1));
    assertIdle();
  }

  @Test
  public void researchNetwork_joinsTheBiggestLabs() {
    planet(3, 1, RICH);
    fixtures.inTransaction(() -> userRepository.findById(alice).orElseThrow()
        .setTechnologyLevel(TechnologyKind.INTERGALACTIC_RESEARCH_NETWORK, 1));

    // One more lab joins, the colony's: 3.6 * 800 / (1 + 2 + 3) / 1.2.
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    assertThat(runningTime(home)).isEqualTo(Duration.ofSeconds(400));
    act(home, "cancel", 1);

    // This one needs a lab of level 3, so home's doesn't join: 3.6 * 1200 / (1 + 3) / 1.2.
    research(colony, TechnologyKindDto.ESPIONAGE_TECHNOLOGY);
    assertThat(runningTime(colony)).isEqualTo(Duration.ofSeconds(900));
  }

  // The entries behind a network, and what would be added behind it, already count on it.
  @Test
  public void queuedResearchNetwork_countsOnThePage() {
    setLab(home, 10);
    setLab(colony, 10);
    fixtures.inTransaction(() -> {
      user().setTechnologyLevel(TechnologyKind.COMPUTER_TECHNOLOGY, 8);
      user().setTechnologyLevel(TechnologyKind.HYPERSPACE_TECHNOLOGY, 8);
    });

    research(home, TechnologyKindDto.INTERGALACTIC_RESEARCH_NETWORK);
    fixtures.actAs(alice);
    // 3.6 * 800 / (1 + 10 + 10) / 1.2
    assertThat(technologyService.getTechnologiesAndQueuePair(home).technologies())
        .filteredOn(technology -> technology.kind() == TechnologyKindDto.ENERGY_TECHNOLOGY)
        .extracting(TechnologyDto::effectiveLabLevel, TechnologyDto::researchTime)
        .containsExactly(tuple(20, 114L));

    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    var queue = shownQueue();
    assertThat(queue).extracting(TechnologyQueueEntryDto::effectiveLabLevel).containsExactly(10, 20);
    var networkAt = events.runNext();
    var energyAt = events.runNext();
    assertThat(Duration.between(networkAt.toInstant(), energyAt.toInstant())).isEqualTo(Duration.ofSeconds(114));
    assertThat(queue).extracting(entry -> entry.finishAt().toInstant())
        .containsExactly(networkAt.toInstant(), energyAt.toInstant());
  }

  @Test
  public void research_refused() {
    // It needs a bigger lab.
    assertRefused(home, "research", TechnologyKindDto.ESPIONAGE_TECHNOLOGY,
        TechnologyQueueErrorDto.REQUIREMENTS_NOT_MET);
    // It needs the energy technology, which counts once it is in the queue.
    assertRefused(home, "research", TechnologyKindDto.IMPULSE_DRIVE, TechnologyQueueErrorDto.REQUIREMENTS_NOT_MET);
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(home, TechnologyKindDto.IMPULSE_DRIVE);
    act(home, "cancel", 2);
    act(home, "cancel", 1);

    var poor = planet(3, 12, 0);
    assertRefused(poor, "research", TechnologyKindDto.ENERGY_TECHNOLOGY,
        TechnologyQueueErrorDto.NOT_ENOUGH_RESOURCES);
    // It costs nothing but needs 300000 energy.
    assertRefused(poor, "research", TechnologyKindDto.GRAVITON_TECHNOLOGY, TechnologyQueueErrorDto.NOT_ENOUGH_ENERGY);

    for (var i = 0; i < 10; i++) {
      research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    }
    assertRefused(home, "research", TechnologyKindDto.COMPUTER_TECHNOLOGY, TechnologyQueueErrorDto.QUEUE_FULL);
  }

  @Test
  public void cancel_refundsThePlanetThatPaid() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(colony, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    var event = event();

    // A waiting entry wasn't paid for.
    act(home, "cancel", 2);
    assertThat(user().getTechnologyQueue()).containsExactly(
        Map.entry(1, new TechnologyQueueEntry(TechnologyKind.ENERGY_TECHNOLOGY, home)),
        Map.entry(3, new TechnologyQueueEntry(TechnologyKind.COMPUTER_TECHNOLOGY, colony)));
    assertResources(home, RICH, RICH - 800, RICH - 400);
    assertThat(event()).usingRecursiveComparison().isEqualTo(event);

    // The next entry starts on the colony in place of the running one.
    act(home, "cancel", 1);
    assertThat(user().getTechnologyQueue()).containsExactly(
        Map.entry(3, new TechnologyQueueEntry(TechnologyKind.COMPUTER_TECHNOLOGY, colony)));
    assertResources(home, RICH, RICH, RICH);
    assertResources(colony, RICH, RICH - 400, RICH - 600);
    assertThat(runningTime(home)).isEqualTo(Duration.ofSeconds(360));

    act(home, "cancel", 3);
    assertResources(colony, RICH, RICH, RICH);
    assertIdle();
  }

  @Test
  public void move_swapsTwoEntries() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(colony, TechnologyKindDto.ESPIONAGE_TECHNOLOGY);
    research(colony, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    var event = event();

    act(home, "move-up", 3);
    assertQueue(TechnologyKind.ENERGY_TECHNOLOGY, TechnologyKind.COMPUTER_TECHNOLOGY,
        TechnologyKind.ESPIONAGE_TECHNOLOGY);
    assertThat(event()).usingRecursiveComparison().isEqualTo(event);
    assertResources(colony, RICH, RICH, RICH);

    // The computer technology starts on the colony, and home gets its resources back.
    act(home, "move-down", 1);
    assertQueue(TechnologyKind.COMPUTER_TECHNOLOGY, TechnologyKind.ENERGY_TECHNOLOGY,
        TechnologyKind.ESPIONAGE_TECHNOLOGY);
    assertThat(runningTime(colony)).isEqualTo(Duration.ofSeconds(360));
    assertResources(home, RICH, RICH, RICH);
    assertResources(colony, RICH, RICH - 400, RICH - 600);

    act(home, "move-up", 2);
    assertQueue(TechnologyKind.ENERGY_TECHNOLOGY, TechnologyKind.COMPUTER_TECHNOLOGY,
        TechnologyKind.ESPIONAGE_TECHNOLOGY);
    assertThat(runningTime(home)).isEqualTo(Duration.ofSeconds(960));
    assertResources(home, RICH, RICH - 800, RICH - 400);
    assertResources(colony, RICH, RICH, RICH);
  }

  @Test
  public void move_onOnePlanet() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(home, TechnologyKindDto.COMPUTER_TECHNOLOGY);

    act(home, "move-down", 1);
    assertQueue(TechnologyKind.COMPUTER_TECHNOLOGY, TechnologyKind.ENERGY_TECHNOLOGY);
    assertResources(home, RICH, RICH - 400, RICH - 600);
    assertThat(runningTime(home)).isEqualTo(Duration.ofSeconds(480));

    act(home, "cancel", 1);
    assertQueue(TechnologyKind.ENERGY_TECHNOLOGY);
    assertResources(home, RICH, RICH - 800, RICH - 400);
    assertThat(runningTime(home)).isEqualTo(Duration.ofSeconds(960));
  }

  @Test
  public void cancel_firstOfTwoLevels() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(home, TechnologyKindDto.IMPULSE_DRIVE);

    act(home, "cancel", 1);

    // What was the second level is the first now, which the impulse drive needs.
    assertThat(shownQueue()).extracting(TechnologyQueueEntryDto::sequence, TechnologyQueueEntryDto::level)
        .containsExactly(tuple(2, 1), tuple(3, 1));
    assertResources(home, RICH, RICH - 800, RICH - 400);
    assertRefused(home, "cancel", 2, TechnologyQueueErrorDto.CANNOT_CANCEL);
  }

  @Test
  public void cancelAndMove_refused() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(home, TechnologyKindDto.IMPULSE_DRIVE);
    // The impulse drive needs the energy technology before it.
    assertRefused(home, "cancel", 1, TechnologyQueueErrorDto.CANNOT_CANCEL);
    assertRefused(home, "move-down", 1, TechnologyQueueErrorDto.CANNOT_MOVE);
    assertRefused(home, "move-up", 2, TechnologyQueueErrorDto.CANNOT_MOVE);
    // The first and the last.
    assertRefused(home, "move-up", 1, TechnologyQueueErrorDto.CANNOT_MOVE);
    assertRefused(home, "move-down", 2, TechnologyQueueErrorDto.CANNOT_MOVE);
    for (var action : List.of("cancel", "move-up", "move-down")) {
      assertRefused(home, action, 3, TechnologyQueueErrorDto.NO_SUCH_QUEUE_ENTRY);
    }

    // The next entry's planet can't pay.
    act(home, "cancel", 2);
    var poor = planet(3, 1, 0);
    research(poor, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    assertNextCannotStart(TechnologyQueueErrorDto.NOT_ENOUGH_RESOURCES);
    act(home, "cancel", 2);

    // The graviton technology costs nothing but needs 300000 energy.
    var labs = planet(4, 12, 0);
    research(labs, TechnologyKindDto.GRAVITON_TECHNOLOGY);
    assertNextCannotStart(TechnologyQueueErrorDto.NOT_ENOUGH_ENERGY);
  }

  @Test
  public void cancelAndMove_refundPaysOnTheSamePlanet() {
    // Enough for either technology, but not for both.
    var planet = planet(5, 1, new Resources(0, 800, 600));
    research(planet, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(planet, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    assertNextCanStart();
    act(planet, "move-down", 1);
    act(planet, "cancel", 1);
    assertQueue(TechnologyKind.ENERGY_TECHNOLOGY);
    act(planet, "cancel", 2);

    // The refund for home would pay for this one.
    var poor = planet(6, 1, new Resources(0, 0, 300));
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(poor, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    assertNextCannotStart(TechnologyQueueErrorDto.NOT_ENOUGH_RESOURCES);
  }

  // The graviton technology costs nothing, so it takes one second, and the scheduler thread finishes it.
  @Test
  public void graviton_startsWithEnoughEnergy() {
    var labs = fixtures.planet(alice, 1, 1, 4, body -> body.setBuildings(
        Map.of(BuildingKind.RESEARCH_LAB, 12, BuildingKind.SOLAR_PLANT, 90)));
    research(labs, TechnologyKindDto.GRAVITON_TECHNOLOGY);
    awaitGraviton(1);

    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(labs, TechnologyKindDto.GRAVITON_TECHNOLOGY);
    assertNextCanStart();
    act(home, "move-down", 1);
    awaitGraviton(2);

    // The energy technology is running again.
    research(labs, TechnologyKindDto.GRAVITON_TECHNOLOGY);
    act(home, "cancel", 2);
    awaitGraviton(3);
    assertIdle();

    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(labs, TechnologyKindDto.GRAVITON_TECHNOLOGY);
    events.runNext();
    assertQueue(TechnologyKind.GRAVITON_TECHNOLOGY);
  }

  @Test
  public void cancelAndMove_nextLabTooSmall() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(colony, TechnologyKindDto.ESPIONAGE_TECHNOLOGY);
    // The espionage technology needs level 3.
    setLab(colony, 2);

    assertThat(shownQueue())
        .extracting(TechnologyQueueEntryDto::upMovable, TechnologyQueueEntryDto::downMovable,
            TechnologyQueueEntryDto::cancelable)
        .containsExactly(tuple(false, false, false), tuple(false, false, true));
    assertRefused(home, "cancel", 1, TechnologyQueueErrorDto.REQUIREMENTS_NOT_MET);
    assertRefused(home, "move-down", 1, TechnologyQueueErrorDto.REQUIREMENTS_NOT_MET);
    assertRefused(home, "move-up", 2, TechnologyQueueErrorDto.REQUIREMENTS_NOT_MET);
    assertResources(colony, RICH, RICH, RICH);

    setLab(colony, 3);
    act(home, "cancel", 1);
    assertQueue(TechnologyKind.ESPIONAGE_TECHNOLOGY);
  }

  @Test
  public void finishedEntry_dropsThoseThatCannotStart() {
    var poor = planet(3, 12, 0);
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(poor, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    research(poor, TechnologyKindDto.GRAVITON_TECHNOLOGY);
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);

    var finishedAt = events.runNext();

    assertThat(user().getTechnologyQueue()).containsExactly(
        Map.entry(4, new TechnologyQueueEntry(TechnologyKind.ENERGY_TECHNOLOGY, home)));
    // The second level: 3.6 * 1600 / (1 + 2).
    assertThat(Duration.between(finishedAt.toInstant(), event().getAt().toInstant()))
        .isEqualTo(Duration.ofSeconds(1920));
    assertResources(home, RICH, RICH - 2400, RICH - 1200);
  }

  @Test
  public void finishedEntry_dropsThoseWithoutTheirLab() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(colony, TechnologyKindDto.ESPIONAGE_TECHNOLOGY);
    research(colony, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    // The espionage technology needs level 3.
    setLab(colony, 2);

    events.runNext();

    assertQueue(TechnologyKind.COMPUTER_TECHNOLOGY);
    assertResources(colony, RICH, RICH - 400, RICH - 600);
  }

  @Test
  public void finishedEntry_countsFromItsEnd() {
    fixtures.inTransaction(() -> user().setTechnologyLevel(TechnologyKind.ENERGY_TECHNOLOGY, 5));
    // The mine lacks energy, so it depends on what the reactor makes of the energy technology.
    var reactor = fixtures.planet(alice, 1, 1, 12, body -> body.setBuildings(
        Map.of(BuildingKind.METAL_MINE, 20, BuildingKind.FUSION_REACTOR, 10)));
    var from = body(reactor).getUpdatedAt().toInstant();

    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    var finishedAt = events.runNext().toInstant();
    fixtures.inTransaction(() -> bodyServiceInternal.updateResourcesAndShipyard(body(reactor),
        Date.from(finishedAt.plus(Duration.ofHours(1)))));

    // 2352 an hour with level 5, then 2571 with level 6.
    var researchHours = Duration.between(from, finishedAt).toSeconds() / 3600.0;
    assertThat(body(reactor).getResources().getMetal()).isCloseTo(2352 * researchHours + 2571, within(0.01));
  }

  // The page offers no research on a moon, but a request for it is accepted.
  @Test
  public void destroyedMoon_losesItsEntries() {
    var moon = fixtures.moon(alice, 1, 1, 2);
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(moon, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    research(colony, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    var event = event();

    fixtures.inTransaction(() -> bodyServiceInternal.destroyMoon(body(moon)));

    assertThat(user().getTechnologyQueue()).containsExactly(
        Map.entry(1, new TechnologyQueueEntry(TechnologyKind.ENERGY_TECHNOLOGY, home)),
        Map.entry(3, new TechnologyQueueEntry(TechnologyKind.COMPUTER_TECHNOLOGY, colony)));
    assertThat(event()).usingRecursiveComparison().isEqualTo(event);
    assertThat(mvc.get().uri("/technologies").param("body", "" + home).with(fixtures.signedIn(alice))).hasStatusOk();
  }

  @Test
  public void abandonPlanet_refusedForAnEntryOnItsMoon() {
    var moon = fixtures.moon(alice, 1, 1, 2);
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    research(moon, TechnologyKindDto.COMPUTER_TECHNOLOGY);

    assertThat(abandon(colony)).hasRedirectedUrl(
        "/body-settings/abandon?body=" + colony + "&error=" + BodySettingsErrorDto.TECHNOLOGY_QUEUE_ENTRY_EXISTS);
    assertThat(bodyRepository.findAllById(List.of(colony, moon))).hasSize(2);

    act(home, "cancel", 2);
    assertThat(abandon(colony)).hasRedirectedUrl("/overview?body=" + home);
    assertThat(bodyRepository.findAllById(List.of(colony, moon))).isEmpty();
  }

  // Behind a running entry a request is also accepted without the lab, which the page doesn't offer.
  @Test
  public void page_offersWhatIsAccepted() {
    var labs = planet(4, 12, RICH);
    assertOffersWhatIsAccepted(home);
    assertOffersWhatIsAccepted(labs);
    // Enough for the energy technology, but not for the computer technology.
    assertOffersWhatIsAccepted(fixtures.planet(alice, 1, 1, 5, body -> {
      body.setBuildings(Map.of(BuildingKind.RESEARCH_LAB, 1));
      body.setResources(new Resources(0, 800, 400));
    }));

    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    assertOffersWhatIsAccepted(labs);
    for (var i = 0; i < 9; i++) {
      research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);
    }
    assertOffersWhatIsAccepted(labs);
  }

  @Test
  public void page_countsTheQueueInCost() {
    research(home, TechnologyKindDto.ENERGY_TECHNOLOGY);

    fixtures.actAs(alice);
    assertThat(technologyService.getTechnologiesAndQueuePair(home).technologies())
        .filteredOn(technology -> technology.kind() == TechnologyKindDto.ENERGY_TECHNOLOGY)
        .extracting(TechnologyDto::currentLevel, TechnologyDto::futureLevel,
            technology -> technology.cost().getCrystal())
        .containsExactly(tuple(0, 1, 1600.0));
  }

  @Test
  public void errors_haveAMessage() {
    for (var error : TechnologyQueueErrorDto.values()) {
      assertThat(mvc.get().uri("/technologies").param("body", "" + home).param("error", error.name())
          .with(fixtures.signedIn(alice)))
          .hasStatusOk()
          .bodyText().contains("<td class=\"error\">").doesNotContain("??");
    }
  }

  private long planet(int position, int labLevel, double resources) {
    return planet(position, labLevel, new Resources(resources, resources, resources));
  }

  private long planet(int position, int labLevel, Resources resources) {
    return fixtures.planet(alice, 1, 1, position, body -> {
      body.setBuildings(Map.of(BuildingKind.RESEARCH_LAB, labLevel));
      body.setResources(resources);
    });
  }

  private void setLab(long body, int level) {
    fixtures.inTransaction(() -> body(body).setBuildingLevel(BuildingKind.RESEARCH_LAB, level));
  }

  private void research(long body, TechnologyKindDto kind) {
    act(body, "research", kind);
  }

  // The argument is a kind or a sequence number.
  private void act(long body, String action, Object argument) {
    assertThat(request(body, action, argument)).hasRedirectedUrl("/technologies?body=" + body);
  }

  private void assertRefused(long bodyId, String action, Object argument, TechnologyQueueErrorDto error) {
    var queue = user().getTechnologyQueue();
    var resources = body(bodyId).getResources();
    var eventsBefore = eventRepository.findAll();

    assertThat(request(bodyId, action, argument))
        .hasRedirectedUrl("/technologies?body=" + bodyId + "&error=" + error);

    assertThat(user().getTechnologyQueue()).isEqualTo(queue);
    assertThat(body(bodyId).getResources()).usingRecursiveComparison().isEqualTo(resources);
    assertThat(eventRepository.findAll()).usingRecursiveComparison().isEqualTo(eventsBefore);
  }

  // The second entry can't take the place of the first.
  private void assertNextCannotStart(TechnologyQueueErrorDto error) {
    assertThat(shownQueue().getFirst())
        .extracting(TechnologyQueueEntryDto::downMovable, TechnologyQueueEntryDto::cancelable)
        .containsExactly(false, false);
    assertRefused(home, "cancel", 1, error);
    assertRefused(home, "move-down", 1, error);
  }

  // The second entry can take the place of the first.
  private void assertNextCanStart() {
    assertThat(shownQueue().getFirst())
        .extracting(TechnologyQueueEntryDto::downMovable, TechnologyQueueEntryDto::cancelable)
        .containsExactly(true, true);
  }

  private void awaitGraviton(int level) {
    await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
        assertThat(user().getTechnologyLevel(TechnologyKind.GRAVITON_TECHNOLOGY)).isEqualTo(level));
  }

  private void assertOffersWhatIsAccepted(long body) {
    fixtures.actAs(alice);
    var offered = technologyService.getTechnologiesAndQueuePair(body).technologies().stream()
        .filter(TechnologyDto::canResearchNow).map(TechnologyDto::kind).toList();
    var accepted = new ArrayList<TechnologyKindDto>();
    for (var kind : TechnologyKindDto.values()) {
      if ("/technologies?body=%d".formatted(body)
          .equals(request(body, "research", kind).getResponse().getRedirectedUrl())) {
        accepted.add(kind);
        act(body, "cancel", user().getTechnologyQueue().lastKey());
      }
    }
    assertThat(offered).containsExactlyInAnyOrderElementsOf(accepted);
  }

  private MvcTestResult request(long body, String action, Object argument) {
    return mvc.post().uri("/technologies/" + action).param("body", "" + body)
        .param(argument instanceof TechnologyKindDto ? "kind" : "sequence-number", "" + argument)
        .with(fixtures.signedIn(alice)).with(csrf()).exchange();
  }

  private MvcTestResult abandon(long planet) {
    return mvc.post().uri("/body-settings/abandon").param("body", "" + planet).param("password", Fixtures.PASSWORD)
        .with(fixtures.signedIn(alice)).with(csrf()).exchange();
  }

  private List<TechnologyQueueEntryDto> shownQueue() {
    fixtures.actAs(alice);
    return technologyService.getTechnologiesAndQueuePair(home).queue();
  }

  private User user() {
    return userRepository.findById(alice).orElseThrow();
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  // The only event.
  private Event event() {
    assertThat(eventRepository.count()).isEqualTo(1);
    return eventRepository.findAll().getFirst();
  }

  // From the last change of the queue, on this body, to the end of the running entry.
  private Duration runningTime(long body) {
    return Duration.between(body(body).getUpdatedAt().toInstant(), event().getAt().toInstant());
  }

  private void assertResources(long body, double metal, double crystal, double deuterium) {
    assertThat(body(body).getResources()).usingRecursiveComparison()
        .isEqualTo(new Resources(metal, crystal, deuterium));
  }

  private void assertQueue(TechnologyKind... kinds) {
    assertThat(user().getTechnologyQueue().values()).extracting(TechnologyQueueEntry::kind).containsExactly(kinds);
  }

  private void assertIdle() {
    assertThat(user().getTechnologyQueue()).isEmpty();
    assertThat(eventRepository.count()).isZero();
  }
}
