package com.github.retro_game.retro_game.service.impl;

import com.github.retro_game.retro_game.dto.BuildingKindDto;
import com.github.retro_game.retro_game.dto.TechnologyKindDto;
import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.BuildingQueueAction;
import com.github.retro_game.retro_game.entity.BuildingQueueEntry;
import com.github.retro_game.retro_game.entity.Coordinates;
import com.github.retro_game.retro_game.entity.CoordinatesKind;
import com.github.retro_game.retro_game.entity.Event;
import com.github.retro_game.retro_game.entity.EventKind;
import com.github.retro_game.retro_game.entity.Flight;
import com.github.retro_game.retro_game.entity.Mission;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.TechnologyQueueEntry;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.integration.Fixtures;
import com.github.retro_game.retro_game.integration.IntegrationTest;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.EventRepository;
import com.github.retro_game.retro_game.repository.FlightRepository;
import com.github.retro_game.retro_game.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.Date;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

// Events whose rows are gone or have changed. A handler is called with an event that is not due,
// which the scheduler thread leaves alone.
class EventSchedulerIntegrationTest extends IntegrationTest {
  private static final long MISSING_ID = Long.MAX_VALUE;

  @Autowired
  private EventScheduler eventScheduler;
  @Autowired
  private BodyServiceInternal bodyService;
  @Autowired
  private BuildingsServiceInternal buildingsService;
  @Autowired
  private FlightServiceInternal flightService;
  @Autowired
  private TechnologyServiceInternal technologyService;
  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private EventRepository eventRepository;
  @Autowired
  private FlightRepository flightRepository;
  @Autowired
  private UserRepository userRepository;

  @Test
  void flightEvent_flightGone_isDropped() {
    var event = storedEvent(inSeconds(3600), EventKind.FLIGHT, MISSING_ID);

    flightService.handle(event);

    assertThat(eventRepository.count()).isZero();
  }

  @Test
  void buildingEvent_bodyGone_isDropped() {
    var event = storedEvent(inSeconds(3600), EventKind.BUILDING_QUEUE, MISSING_ID);

    buildingsService.handle(event);

    assertThat(eventRepository.count()).isZero();
  }

  @Test
  void technologyEvent_userGone_isDropped() {
    var event = storedEvent(inSeconds(3600), EventKind.TECHNOLOGY_QUEUE, MISSING_ID);

    technologyService.handle(event);

    assertThat(eventRepository.count()).isZero();
  }

  @Test
  void technologyEvent_bodyOfNextEntryGone_startsTheEntryBehindIt() {
    var userId = fixtures.user("alice");
    // Enough for the second level of the energy technology.
    var planetId = fixtures.planet(userId, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.RESEARCH_LAB, 1));
      body.setResources(new Resources(0, 1600, 800));
    });
    fixtures.inTransaction(() -> userRepository.findById(userId).orElseThrow().setTechnologyQueue(new TreeMap<>(Map.of(
        1, new TechnologyQueueEntry(TechnologyKind.ENERGY_TECHNOLOGY, planetId),
        2, new TechnologyQueueEntry(TechnologyKind.COMPUTER_TECHNOLOGY, MISSING_ID),
        3, new TechnologyQueueEntry(TechnologyKind.ENERGY_TECHNOLOGY, planetId)))));
    var event = storedEvent(inSeconds(3600), EventKind.TECHNOLOGY_QUEUE, userId);

    technologyService.handle(event);

    var user = userRepository.findById(userId).orElseThrow();
    assertThat(user.getTechnologyLevel(TechnologyKind.ENERGY_TECHNOLOGY)).isEqualTo(1);
    assertThat(user.getTechnologyQueue()).containsOnlyKeys(3);
    assertThat(eventRepository.findAll()).extracting(Event::getKind, Event::getParam)
        .containsExactly(tuple(EventKind.TECHNOLOGY_QUEUE, userId));
  }

  // Cancelling the running entry moves the event to the end of the next one.
  @Test
  void buildingEvent_movedSinceRead_isIgnored() {
    var planetId = richPlanet(fixtures.user("alice"));
    buildingsService.construct(planetId, BuildingKindDto.METAL_MINE);
    buildingsService.construct(planetId, BuildingKindDto.CRYSTAL_MINE);
    var staleEvent = onlyEvent();
    buildingsService.cancel(planetId, 1);

    assertBuildingEventIsIgnored(planetId, staleEvent);
  }

  // Cancelling the only entry deletes the event, and a new entry gets its own.
  @Test
  void buildingEvent_replacedSinceRead_isIgnored() {
    var planetId = richPlanet(fixtures.user("alice"));
    buildingsService.construct(planetId, BuildingKindDto.METAL_MINE);
    var staleEvent = onlyEvent();
    buildingsService.cancel(planetId, 1);
    buildingsService.construct(planetId, BuildingKindDto.CRYSTAL_MINE);

    assertBuildingEventIsIgnored(planetId, staleEvent);
  }

  @Test
  void technologyEvent_movedSinceRead_isIgnored() {
    var userId = fixtures.user("alice");
    var planetId = richPlanet(userId);
    fixtures.actAs(userId);
    technologyService.research(planetId, TechnologyKindDto.ENERGY_TECHNOLOGY);
    technologyService.research(planetId, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    var staleEvent = onlyEvent();
    technologyService.cancel(planetId, 1);

    assertTechnologyEventIsIgnored(userId, staleEvent);
  }

  @Test
  void technologyEvent_replacedSinceRead_isIgnored() {
    var userId = fixtures.user("alice");
    var planetId = richPlanet(userId);
    fixtures.actAs(userId);
    technologyService.research(planetId, TechnologyKindDto.ENERGY_TECHNOLOGY);
    var staleEvent = onlyEvent();
    technologyService.cancel(planetId, 1);
    technologyService.research(planetId, TechnologyKindDto.COMPUTER_TECHNOLOGY);

    assertTechnologyEventIsIgnored(userId, staleEvent);
  }

  // A recall deletes the arrival event and schedules the return.
  @Test
  void flightEvent_deletedSinceRead_isIgnored() {
    var returnAt = inSeconds(7200);
    var flightId = transport(null, returnAt);
    var returnEvent = storedEvent(returnAt, EventKind.FLIGHT, flightId);
    var arrivalEvent = new Event(MISSING_ID, inSeconds(3600), EventKind.FLIGHT, flightId);

    flightService.handle(arrivalEvent);

    assertThat(flightRepository.existsById(flightId)).isTrue();
    assertThat(eventRepository.findAll()).extracting(Event::getId).containsExactly(returnEvent.getId());
  }

  // A fleet that joins a party can delay it, which moves the party's event.
  @Test
  void flightEvent_movedSinceRead_isIgnored() {
    var arrivalAt = inSeconds(7200);
    var flightId = transport(arrivalAt, inSeconds(14400));
    var event = storedEvent(arrivalAt, EventKind.FLIGHT, flightId);
    var staleEvent = new Event(event.getId(), inSeconds(3600), EventKind.FLIGHT, flightId);

    flightService.handle(staleEvent);

    assertThat(eventRepository.findAll()).extracting(Event::getId, e -> e.getAt().toInstant())
        .containsExactly(tuple(event.getId(), arrivalAt.toInstant()));
  }

  // Recalling the leader of a party hands the party's event to the next fleet.
  @Test
  void flightEvent_handedOverSinceRead_isIgnored() {
    var arrivalAt = inSeconds(3600);
    var flightId = transport(arrivalAt, inSeconds(7200));
    var event = storedEvent(arrivalAt, EventKind.FLIGHT, MISSING_ID);
    var staleEvent = new Event(event.getId(), arrivalAt, EventKind.FLIGHT, flightId);

    flightService.handle(staleEvent);

    assertThat(eventRepository.findAll()).extracting(Event::getId, Event::getParam)
        .containsExactly(tuple(event.getId(), MISSING_ID));
  }

  @Test
  void schedulerThread_handlesTheEventBehindAnOrphan() {
    var userId = fixtures.user("alice");
    var planetId = fixtures.planet(userId, 1, 1, 1, body -> body.setBuildingQueue(new TreeMap<>(Map.of(
        1, new BuildingQueueEntry(BuildingKind.METAL_MINE, BuildingQueueAction.CONSTRUCT)))));
    fixtures.inTransaction(() -> {
      eventScheduler.schedule(new Event(0, inSeconds(-2), EventKind.FLIGHT, MISSING_ID));
      eventScheduler.schedule(new Event(0, inSeconds(-1), EventKind.BUILDING_QUEUE, planetId));
    });

    await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
      assertThat(eventRepository.count()).isZero();
      assertThat(bodyRepository.findById(planetId).orElseThrow().getBuildingLevel(BuildingKind.METAL_MINE))
          .isEqualTo(1);
    });
  }

  // The arrival event gives way to the return event.
  @Test
  void schedulerThread_handlesADueFlight() {
    var arrivalAt = inSeconds(-1);
    var returnAt = inSeconds(3600);
    var flightId = transport(arrivalAt, returnAt);
    fixtures.inTransaction(() -> eventScheduler.schedule(new Event(0, arrivalAt, EventKind.FLIGHT, flightId)));

    await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
        assertThat(eventRepository.findAll()).extracting(e -> e.getAt().toInstant(), Event::getParam)
            .containsExactly(tuple(returnAt.toInstant(), flightId)));
  }

  // The research must not take the planet past the mine, which is finished five hours later.
  @Test
  void schedulerThread_catchesUpInOrder() {
    var userId = fixtures.user("alice");
    var from = inSeconds(-36000);
    var planetId = overdueResearchAndMine(userId, from, 400);

    assertThat(userRepository.findById(userId).orElseThrow().getTechnologies()).containsAllEntriesOf(
        Map.of(TechnologyKind.ENERGY_TECHNOLOGY, 1, TechnologyKind.COMPUTER_TECHNOLOGY, 1));
    fixtures.inTransaction(() -> bodyService.updateResourcesAndShipyard(bodyRepository.findById(planetId).orElseThrow(),
        Date.from(from.toInstant().plusSeconds(36000))));
    // 20 an hour, and 53 with the mine.
    assertThat(bodyRepository.findById(planetId).orElseThrow().getResources().getMetal())
        .isCloseTo(5 * 20 + 5 * 53, within(0.01));
  }

  // The planet has the missing crystal by now, but it didn't when the first research was finished.
  @Test
  void schedulerThread_dropsAResearchThatWasNotAffordable() {
    var userId = fixtures.user("alice");
    overdueResearchAndMine(userId, inSeconds(-36000), 395);

    var user = userRepository.findById(userId).orElseThrow();
    assertThat(user.getTechnologyLevel(TechnologyKind.COMPUTER_TECHNOLOGY)).isZero();
    assertThat(user.getTechnologyQueue()).isEmpty();
  }

  private static Date inSeconds(long seconds) {
    return Date.from(Fixtures.now().toInstant().plusSeconds(seconds));
  }

  // The crystal mine is the only entry left, and it stays unfinished.
  private void assertBuildingEventIsIgnored(long planetId, Event staleEvent) {
    var event = onlyEvent();

    buildingsService.handle(staleEvent);

    var planet = bodyRepository.findById(planetId).orElseThrow();
    assertThat(planet.getBuildingLevel(BuildingKind.CRYSTAL_MINE)).isZero();
    assertThat(planet.getBuildingQueue().values()).extracting(BuildingQueueEntry::kind)
        .containsExactly(BuildingKind.CRYSTAL_MINE);
    assertThat(onlyEvent()).usingRecursiveComparison().isEqualTo(event);
  }

  // The computer technology is the only entry left, and it stays unfinished.
  private void assertTechnologyEventIsIgnored(long userId, Event staleEvent) {
    var event = onlyEvent();

    technologyService.handle(staleEvent);

    var user = userRepository.findById(userId).orElseThrow();
    assertThat(user.getTechnologyLevel(TechnologyKind.COMPUTER_TECHNOLOGY)).isZero();
    assertThat(user.getTechnologyQueue().values()).extracting(TechnologyQueueEntry::kind)
        .containsExactly(TechnologyKind.COMPUTER_TECHNOLOGY);
    assertThat(onlyEvent()).usingRecursiveComparison().isEqualTo(event);
  }

  private Event onlyEvent() {
    assertThat(eventRepository.count()).isEqualTo(1);
    return eventRepository.findAll().getFirst();
  }

  private long richPlanet(long userId) {
    return fixtures.planet(userId, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.RESEARCH_LAB, 1));
      body.setResources(new Resources(1e6, 1e6, 1e6));
    });
  }

  // An energy technology finished at the time, with a computer technology behind it, and a metal mine five hours later.
  // Returns the planet when the scheduler thread has caught up.
  private long overdueResearchAndMine(long userId, Date at, double crystal) {
    var planetId = fixtures.planet(userId, 1, 1, 1, body -> {
      body.setUpdatedAt(at);
      body.setBuildings(Map.of(BuildingKind.RESEARCH_LAB, 1, BuildingKind.SOLAR_PLANT, 1));
      body.setResources(new Resources(0, crystal, 600));
      body.setBuildingQueue(new TreeMap<>(Map.of(
          1, new BuildingQueueEntry(BuildingKind.METAL_MINE, BuildingQueueAction.CONSTRUCT))));
    });
    fixtures.inTransaction(() -> {
      userRepository.findById(userId).orElseThrow().setTechnologyQueue(new TreeMap<>(Map.of(
          1, new TechnologyQueueEntry(TechnologyKind.ENERGY_TECHNOLOGY, planetId),
          2, new TechnologyQueueEntry(TechnologyKind.COMPUTER_TECHNOLOGY, planetId))));
      eventScheduler.schedule(new Event(0, at, EventKind.TECHNOLOGY_QUEUE, userId));
      eventScheduler.schedule(new Event(0, Date.from(at.toInstant().plusSeconds(18000)), EventKind.BUILDING_QUEUE,
          planetId));
    });
    await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(eventRepository.count()).isZero());
    return planetId;
  }

  private Event storedEvent(Date at, EventKind kind, long param) {
    return fixtures.inTransaction(() -> eventRepository.save(new Event(0, at, kind, param)));
  }

  // A small cargo between two planets of one user. A recalled flight has no arrival.
  private long transport(Date arrivalAt, Date returnAt) {
    var userId = fixtures.user("alice");
    var startBodyId = fixtures.planet(userId, 1, 1, 1);
    var targetBodyId = fixtures.planet(userId, 1, 1, 2);
    return fixtures.inTransaction(() -> {
      var user = userRepository.getReferenceById(userId);
      var flight = new Flight();
      flight.setStartUser(user);
      flight.setStartBody(bodyRepository.getReferenceById(startBodyId));
      flight.setTargetUser(user);
      flight.setTargetBody(bodyRepository.getReferenceById(targetBodyId));
      flight.setTargetCoordinates(new Coordinates(1, 1, 2, CoordinatesKind.PLANET));
      flight.setDepartureAt(inSeconds(-3600));
      flight.setArrivalAt(arrivalAt);
      flight.setReturnAt(returnAt);
      flight.setMission(Mission.TRANSPORT);
      flight.setResources(new Resources());
      flight.setUnits(Map.of(UnitKind.SMALL_CARGO, 1));
      return flightRepository.save(flight).getId();
    });
  }
}
