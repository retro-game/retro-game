package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.Coordinates;
import com.github.retro_game.retro_game.entity.CoordinatesKind;
import com.github.retro_game.retro_game.entity.Event;
import com.github.retro_game.retro_game.entity.Flight;
import com.github.retro_game.retro_game.entity.Mission;
import com.github.retro_game.retro_game.entity.Party;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.EventRepository;
import com.github.retro_game.retro_game.repository.FlightRepository;
import com.github.retro_game.retro_game.repository.PartyRepository;
import com.github.retro_game.retro_game.repository.UserRepository;
import com.github.retro_game.retro_game.service.FlightService;
import com.github.retro_game.retro_game.service.PartyService;
import com.github.retro_game.retro_game.service.exception.WrongTargetUserException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.github.retro_game.retro_game.integration.Flights.NO_CARGO;
import static com.github.retro_game.retro_game.integration.Flights.between;
import static com.github.retro_game.retro_game.integration.Flights.planetAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// alice sends her fleets from a moon to bob's colony.
public class PartyIntegrationTest extends IntegrationTest {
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
  private PartyRepository partyRepository;
  @Autowired
  private PartyService partyService;
  @Autowired
  private UserRepository userRepository;

  private long alice;
  private long home;
  private long bob;
  private long bobsHome;
  private long colony;
  private long colonysMoon;
  private long carol;
  private long carolsHome;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice", user -> user.setTechnologies(Map.of(TechnologyKind.COMPUTER_TECHNOLOGY, 5)));
    home = fixtures.moon(alice, 1, 1, 1, body -> {
      body.setResources(new Resources(10000, 10000, 10000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 5));
    });
    bob = fixtures.user("bob");
    bobsHome = fixtures.planet(bob, 1, 1, 2);
    colony = fixtures.planet(bob, 1, 1, 3);
    colonysMoon = fixtures.moon(bob, 1, 1, 3);
    carol = fixtures.user("carol");
    carolsHome = fixtures.moon(carol, 1, 1, 4, body -> {
      body.setResources(new Resources(0, 0, 10000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 5));
    });
    fixtures.rankEqually(alice, bob, carol);
  }

  @Test
  public void create_fromAnAttack() {
    var flight = send(MissionDto.ATTACK);
    assertThat(flightsPage()).hasStatusOk().bodyText().contains("action=\"/party/create\"");

    var result = create(alice, home, flight);

    var party = partyRepository.findAll().getFirst();
    assertThat(result).hasRedirectedUrl("/party?body=" + home + "&party=" + party.getId());
    assertThat(flights.only().getParty().getId()).isEqualTo(party.getId());
    assertThat(mvc.get().uri("/party").param("body", "" + home).param("party", "" + party.getId())
        .with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("alice", "bob");
    assertThat(flightsPage()).hasStatusOk().bodyText().doesNotContain("action=\"/party/create\"");

    // The battle ends the party.
    events.runNext();
    assertThat(partyRepository.count()).isZero();
  }

  @Test
  public void create_refusedWhenThereIsOne() {
    var flight = send(MissionDto.ATTACK);
    create(alice, home, flight);

    assertRefused(create(alice, home, flight), "PARTY_EXISTS");
    assertThat(partyRepository.count()).isEqualTo(1);
  }

  @Test
  public void create_refusedForARecalledFleet() {
    var flight = send(MissionDto.ATTACK);
    fixtures.actAs(alice);
    flightService.recall(home, flight);

    assertRefused(create(alice, home, flight), "FLIGHT_ALREADY_RECALLED");
    assertThat(partyRepository.count()).isZero();
  }

  @Test
  public void create_refusedForAReturningFleet() {
    var flight = send(MissionDto.ATTACK);
    events.runNext();
    // The event ran ahead of the clock.
    jdbcTemplate.update("update flights set arrival_at = ?", new Timestamp(Fixtures.now().getTime()));

    assertRefused(create(alice, home, flight), "FLIGHT_ARRIVED");
    assertThat(partyRepository.count()).isZero();
  }

  @Test
  public void create_refusedForAnotherMission() {
    var flight = send(MissionDto.TRANSPORT);

    assertRefused(create(alice, home, flight), "WRONG_MISSION");
    assertThat(partyRepository.count()).isZero();
  }

  @Test
  public void create_refusedForAFleetOfSomeoneElse() {
    var flight = send(MissionDto.ATTACK);

    assertThat(create(bob, bobsHome, flight))
        .hasRedirectedUrl("/flights?body=" + bobsHome + "&error=UNAUTHORIZED_FLIGHT_ACCESS");
    assertThat(partyRepository.count()).isZero();
  }

  @Test
  public void create_refusedForAFleetThatIsGone() {
    var flight = send(MissionDto.ATTACK);
    events.runNext();
    events.runNext();

    assertRefused(create(alice, home, flight), "FLIGHT_DOES_NOT_EXIST");
  }

  @Test
  public void create_lostRace() {
    var flight = send(MissionDto.ATTACK);

    assertRefused(flights.loseRace("flights", flight, () -> create(alice, home, flight)), "CONCURRENCY");
    assertThat(partyRepository.count()).isZero();
  }

  @Test
  public void invite_fromTheParty() {
    var party = party();

    for (var i = 0; i < 2; i++) {
      assertThat(postInvite(alice, home, party, "Carol"))
          .hasRedirectedUrl("/party?body=" + home + "&party=" + party);
    }

    assertThat(jdbcTemplate.queryForList("select user_id from party_users order by user_id", Long.class))
        .containsExactly(alice, carol);
    // Only the owner invites.
    assertThat(partyPage(alice, home, party)).hasStatusOk().bodyText().contains("carol", "action=\"/party/invite\"");
    assertThat(partyPage(carol, carolsHome, party)).hasStatusOk().bodyText().contains("alice")
        .doesNotContain("action=\"/party/invite\"");
    assertThat(mvc.get().uri("/flights/send").param("body", "" + carolsHome).with(fixtures.signedIn(carol)))
        .hasStatusOk()
        .bodyText().contains("id=\"party_" + party + "\"");
  }

  @Test
  public void invite_refused() {
    var party = party();

    assertThat(postInvite(alice, home, party, "nobody"))
        .hasRedirectedUrl("/party?body=" + home + "&party=" + party + "&error=USER_DOES_NOT_EXIST");
    assertThat(postInvite(carol, carolsHome, party, "carol"))
        .hasRedirectedUrl("/party?body=" + carolsHome + "&party=" + party + "&error=UNAUTHORIZED_PARTY_ACCESS");
    // The page of a party that is gone could not show the error.
    assertThat(postInvite(alice, home, party + 1, "carol"))
        .hasRedirectedUrl("/flights?body=" + home + "&error=PARTY_DOES_NOT_EXIST");
    assertThat(postInvite(alice, home, party, "no_name")).hasStatus(HttpStatus.BAD_REQUEST);

    assertThat(jdbcTemplate.queryForList("select user_id from party_users", Long.class)).containsExactly(alice);
  }

  @Test
  public void invite_lostRace() {
    var party = party();

    // Nothing changes, but the member's row is written.
    var result = flights.loseRace("update party_users set user_id = user_id where party_id = " + party,
        () -> postInvite(alice, home, party, "carol"));

    assertThat(result).hasRedirectedUrl("/party?body=" + home + "&party=" + party + "&error=CONCURRENCY");
    assertThat(jdbcTemplate.queryForList("select user_id from party_users", Long.class)).containsExactly(alice);
  }

  @Test
  public void page_showsTheError() {
    var party = party();

    assertThat(partyPage(alice, home, party)).hasStatusOk().bodyText().doesNotContain("class=\"error\"");
    assertThat(mvc.get().uri("/party").param("body", "" + home).param("party", "" + party)
        .param("error", "USER_DOES_NOT_EXIST").with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("<td class=\"error\">There is no player of that name!</td>", "action=\"/party/invite\"");
  }

  @Test
  public void page_notFound() {
    var party = party();

    assertThat(partyPage(alice, home, party + 1)).hasStatus(HttpStatus.NOT_FOUND);
    // carol isn't invited.
    assertThat(partyPage(carol, carolsHome, party)).hasStatus(HttpStatus.NOT_FOUND);
  }

  // A fleet that is faster than the party waits for it.
  @Test
  public void join_arrivesWithTheParty() {
    var party = party();
    invite(party, "carol");
    var first = flights.only();

    // The party's target and mission count, not the form's.
    assertThat(join(party, "mission", "DESTROY", "position", "9", "kind", "MOON"))
        .hasRedirectedUrl("/flights?body=" + carolsHome);

    var second = flights.last();
    assertThat(second.getParty().getId()).isEqualTo(party);
    assertThat(second.getMission()).isEqualTo(Mission.ATTACK);
    assertThat(second.getTargetBody().getId()).isEqualTo(colony);
    assertThat(second.getTargetCoordinates()).isEqualTo(new Coordinates(1, 1, 3, CoordinatesKind.PLANET));
    assertThat(second.getArrivalAt()).isEqualTo(first.getArrivalAt());
    assertThat(between(second.getArrivalAt(), second.getReturnAt())).isEqualTo(Duration.ofSeconds(4972));
    assertThat(flights.get(first.getId())).extracting(Flight::getArrivalAt, Flight::getReturnAt)
        .containsExactly(first.getArrivalAt(), first.getReturnAt());
    assertThat(eventRepository.findAll()).extracting(Event::getAt, Event::getParam)
        .containsExactly(tuple(first.getArrivalAt(), first.getId()));
    // bob sees the party coming.
    assertThat(partyPage(bob, colony, party)).hasStatusOk().bodyText().contains("alice", "carol");
  }

  // The party waits for a slower fleet, up to 30 % of the time it has left.
  @Test
  public void join_delaysTheParty() {
    var party = party();
    joinAsAlice(party);
    invite(party, "carol");
    var waiting = flightRepository.findAll(Sort.by("id"));
    assertThat(waiting).hasSize(2);

    assertThat(join(party, "factor", "8")).hasRedirectedUrl("/flights?body=" + carolsHome);

    var slow = flights.last();
    assertThat(between(slow.getDepartureAt(), slow.getArrivalAt())).isEqualTo(Duration.ofSeconds(6213));
    assertThat(between(slow.getArrivalAt(), slow.getReturnAt())).isEqualTo(Duration.ofSeconds(6213));
    for (var before : waiting) {
      var delayed = flights.get(before.getId());
      assertThat(delayed.getArrivalAt()).isEqualTo(slow.getArrivalAt());
      assertThat(between(delayed.getArrivalAt(), delayed.getReturnAt()))
          .isEqualTo(between(before.getArrivalAt(), before.getReturnAt()));
    }
    assertThat(eventRepository.findAll()).extracting(Event::getAt, Event::getParam)
        .containsExactly(tuple(slow.getArrivalAt(), waiting.getFirst().getId()));
  }

  // carol needs 4972 seconds: 30 % more than 3825, rounded down.
  @Test
  public void join_atMost30PercentLater() {
    var party = party();
    invite(party, "carol");

    partyArrivesIn(3824);
    assertJoinRefused(join(party), "TOO_LATE");
    // A few seconds to spare, because the clock runs.
    partyArrivesIn(3834);
    assertThat(join(party)).hasRedirectedUrl("/flights?body=" + carolsHome);
  }

  // carol has one slot.
  @Test
  public void join_needsAFreeSlot() {
    var party = party();
    invite(party, "carol");
    assertThat(join(party)).hasRedirectedUrl("/flights?body=" + carolsHome);

    assertJoinRefused(join(party), "NO_MORE_FREE_SLOTS");

    assertThat(flightRepository.count()).isEqualTo(2);
  }

  @Test
  public void join_refused() {
    var party = party();
    var dangling = partyWithoutFlights(colony);

    assertJoinRefused(join(party), "UNAUTHORIZED_PARTY_ACCESS");
    invite(party, "carol");
    invite(party, "bob");
    invite(dangling, "carol");
    assertJoinRefused(join(party, "mission", "TRANSPORT"), "WRONG_MISSION");
    assertJoinRefused(join(party + 1000), "PARTY_DOES_NOT_EXIST");
    assertJoinRefused(join(dangling), "PARTY_DOES_NOT_EXIST");
    // 7099 seconds, and the party has 4984 left.
    assertJoinRefused(join(party, "factor", "7"), "TOO_LATE");
    fixtures.inTransaction(() -> body(bobsHome).setUnits(Map.of(UnitKind.SMALL_CARGO, 1)));
    jdbcTemplate.update("update bodies set deuterium = 1000 where id = ?", bobsHome);
    assertThatThrownBy(() -> flights.send(bobsHome, MissionDto.ATTACK, planetAt(1, 1, 3),
        Map.of(UnitKindDto.SMALL_CARGO, 1), 10, NO_CARGO, party))
        .isInstanceOf(WrongTargetUserException.class);
    assertThat(flightRepository.count()).isEqualTo(1);

    // 64 fleets are the most.
    jdbcTemplate.update("insert into flights (start_user_id, start_body_id, target_user_id, target_body_id," +
        " target_galaxy, target_system, target_position, target_kind, party_id, departure_at, arrival_at, return_at," +
        " mission, metal, crystal, deuterium, units) select start_user_id, start_body_id, target_user_id," +
        " target_body_id, target_galaxy, target_system, target_position, target_kind, party_id, departure_at," +
        " arrival_at, return_at, mission, metal, crystal, deuterium, units from flights, generate_series(1, 63)");
    assertJoinRefused(join(party), "TOO_MANY_PARTY_FLIGHTS");
    jdbcTemplate.update("delete from flights where id = (select max(id) from flights)");
    assertThat(join(party)).hasRedirectedUrl("/flights?body=" + carolsHome);
  }

  @Test
  public void recall_withinAParty() {
    var party = party();
    var first = flights.only();
    var second = joinAsAlice(party);
    var third = joinAsAlice(party);
    flights.letPass(Duration.ofHours(1));
    var arrivalAt = flights.get(first.getId()).getArrivalAt();
    var event = onlyEvent();

    // A member only leaves.
    recall(third);
    assertThat(flights.get(third.getId()).getParty()).isNull();
    assertThat(eventRepository.findById(event.getId()).orElseThrow().getParam()).isEqualTo(first.getId());

    // The leader hands the event over.
    recall(first);
    assertThat(flights.get(first.getId()).getParty()).isNull();
    assertThat(flights.get(second.getId()).getParty().getId()).isEqualTo(party);
    assertThat(eventRepository.findById(event.getId()).orElseThrow())
        .extracting(Event::getAt, Event::getParam).containsExactly(arrivalAt, second.getId());
    assertThat(eventRepository.count()).isEqualTo(3);

    // The last one ends the party.
    recall(second);
    assertThat(partyRepository.count()).isZero();
    assertThat(eventRepository.existsById(event.getId())).isFalse();

    for (var i = 0; i < 3; i++) {
      events.runNext();
    }
    assertThat(flightRepository.count()).isZero();
    assertThat(eventRepository.count()).isZero();
    assertThat(body(home).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(5);
  }

  // The others attack without the leader.
  @Test
  public void recall_ofTheLeader() {
    var party = party();
    var first = flights.only();
    var second = joinAsAlice(party);
    flights.letPass(Duration.ofHours(1));
    recall(first);

    assertThat(events.runNext()).isEqualTo(flights.get(second.getId()).getArrivalAt());

    assertThat(partyRepository.count()).isZero();
    assertThat(flights.get(second.getId()).getParty()).isNull();
    events.runNext();
    events.runNext();
    assertThat(flightRepository.count()).isZero();
    assertThat(body(home).getUnitsCount(UnitKind.SMALL_CARGO)).isEqualTo(5);
  }

  // Older versions let a returning fleet make a party, which then stayed without flights.
  @Test
  public void abandonPlanet_deletesPartiesWithoutFlights() {
    partyWithoutFlights(colony);
    partyWithoutFlights(colonysMoon);
    var other = partyWithoutFlights(bobsHome);

    assertThat(abandon()).hasRedirectedUrl("/overview?body=" + bobsHome);

    assertThat(bodyRepository.findAllById(List.of(colony, colonysMoon))).isEmpty();
    assertThat(partyRepository.findAll()).extracting(Party::getId).containsExactly(other);
    assertThat(jdbcTemplate.queryForList("select party_id from party_users", Long.class)).containsExactly(other);
  }

  @Test
  public void abandonPlanet_refusedWhileAPartyFliesThere() {
    create(alice, home, send(MissionDto.ATTACK));

    assertThat(abandon()).hasRedirectedUrl("/body-settings/abandon?body=" + colony + "&error=FLIGHTS_EXIST");

    assertThat(flights.only().getParty()).isNotNull();
    assertThat(bodyRepository.findAllById(List.of(colony, colonysMoon))).hasSize(2);
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  // Returns the id of the flight, which is the only one.
  private long send(MissionDto mission) {
    flights.send(home, mission, planetAt(1, 1, 3), Map.of(UnitKindDto.SMALL_CARGO, 5));
    return flights.only().getId();
  }

  // A party of one small cargo of alice's, 4984 seconds away from bob's colony.
  private long party() {
    var flight = flights.send(home, MissionDto.ATTACK, planetAt(1, 1, 3), Map.of(UnitKindDto.SMALL_CARGO, 1));
    fixtures.actAs(alice);
    return partyService.create(home, flight.getId());
  }

  private void invite(long party, String name) {
    fixtures.actAs(alice);
    partyService.invite(home, party, name);
  }

  private MvcTestResult postInvite(long user, long body, long party, String name) {
    return mvc.post().uri("/party/invite").param("body", "" + body).param("party", "" + party).param("name", name)
        .with(fixtures.signedIn(user)).with(csrf()).exchange();
  }

  private Flight joinAsAlice(long party) {
    return flights.send(home, MissionDto.ATTACK, planetAt(1, 1, 3), Map.of(UnitKindDto.SMALL_CARGO, 1), 10, NO_CARGO,
        party);
  }

  private void partyArrivesIn(int seconds) {
    jdbcTemplate.update("update flights set arrival_at = ?",
        Timestamp.from(Fixtures.now().toInstant().plusSeconds(seconds)));
  }

  // carol sends a small cargo, 4972 seconds at full speed. The changes are names and values in turn.
  private MvcTestResult join(long party, String... changes) {
    var params = new HashMap<>(Map.of("body", "" + carolsHome, "party", "" + party, "mission", "ATTACK", "galaxy", "1",
        "system", "1", "position", "3", "kind", "PLANET", "factor", "10", "units[SMALL_CARGO]", "1"));
    for (var i = 0; i < changes.length; i += 2) {
      params.put(changes[i], changes[i + 1]);
    }
    var request = mvc.post().uri("/flights/send").with(fixtures.signedIn(carol)).with(csrf());
    params.forEach(request::param);
    return request.exchange();
  }

  private void assertJoinRefused(MvcTestResult result, String error) {
    assertThat(result).hasRedirectedUrl("/flights/send?body=" + carolsHome + "&error=" + error);
  }

  private void recall(Flight flight) {
    fixtures.actAs(alice);
    flightService.recall(home, flight.getId());
  }

  private Event onlyEvent() {
    assertThat(eventRepository.count()).isEqualTo(1);
    return eventRepository.findAll().getFirst();
  }

  private MvcTestResult partyPage(long user, long body, long party) {
    return mvc.get().uri("/party").param("body", "" + body).param("party", "" + party).with(fixtures.signedIn(user))
        .exchange();
  }

  private long partyWithoutFlights(long target) {
    return fixtures.inTransaction(() -> {
      var user = userRepository.getReferenceById(alice);
      var body = bodyRepository.findById(target).orElseThrow();
      return partyRepository.save(new Party(0, user, body.getUser(), body, body.getCoordinates(), Mission.ATTACK,
          List.of(user))).getId();
    });
  }

  private MvcTestResult create(long user, long body, long flight) {
    return mvc.post().uri("/party/create").param("body", "" + body).param("flight", "" + flight)
        .with(fixtures.signedIn(user)).with(csrf()).exchange();
  }

  private MvcTestResult abandon() {
    return mvc.post().uri("/body-settings/abandon").param("body", "" + colony).param("password", Fixtures.PASSWORD)
        .with(fixtures.signedIn(bob)).with(csrf()).exchange();
  }

  private MvcTestResult flightsPage() {
    return mvc.get().uri("/flights").param("body", "" + home).with(fixtures.signedIn(alice)).exchange();
  }

  private void assertRefused(MvcTestResult result, String error) {
    assertThat(result).hasRedirectedUrl("/flights?body=" + home + "&error=" + error);
  }
}
