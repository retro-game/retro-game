package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.CoordinatesDto;
import com.github.retro_game.retro_game.dto.CoordinatesKindDto;
import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.ResourcesDto;
import com.github.retro_game.retro_game.dto.SendFleetParamsDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Flight;
import com.github.retro_game.retro_game.entity.Mission;
import com.github.retro_game.retro_game.entity.Party;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.FlightRepository;
import com.github.retro_game.retro_game.repository.PartyRepository;
import com.github.retro_game.retro_game.repository.UserRepository;
import com.github.retro_game.retro_game.service.FlightService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// alice sends her fleets from a moon to bob's colony.
public class PartyIntegrationTest extends IntegrationTest {
  @Autowired
  private FlightService flightService;
  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private FlightRepository flightRepository;
  @Autowired
  private PartyRepository partyRepository;
  @Autowired
  private UserRepository userRepository;
  @Autowired
  private JdbcTemplate jdbcTemplate;

  private long alice;
  private long home;
  private long bob;
  private long bobsHome;
  private long colony;
  private long colonysMoon;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice");
    home = fixtures.moon(alice, 1, 1, 1, body -> {
      body.setResources(new Resources(10000, 10000, 10000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 5));
    });
    bob = fixtures.user("bob");
    bobsHome = fixtures.planet(bob, 1, 1, 2);
    colony = fixtures.planet(bob, 1, 1, 3);
    colonysMoon = fixtures.moon(bob, 1, 1, 3);
    fixtures.rankEqually(alice, bob);
  }

  @Test
  public void create_fromAnAttack() {
    var flight = send(MissionDto.ATTACK);
    assertThat(flightsPage()).hasStatusOk().bodyText().contains("action=\"/party/create\"");

    var result = create(alice, home, flight);

    var party = partyRepository.findAll().getFirst();
    assertThat(result).hasRedirectedUrl("/party?body=" + home + "&party=" + party.getId());
    assertThat(flight().getParty().getId()).isEqualTo(party.getId());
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

    var request = fixtures.inTransaction(() -> {
      // Nothing changes, but the row is written.
      jdbcTemplate.update("update flights set metal = metal");
      var loser = CompletableFuture.supplyAsync(() -> create(alice, home, flight));
      // It has read the flight and waits to write it.
      await().atMost(Duration.ofSeconds(5)).until(() -> jdbcTemplate.queryForObject(
          "select exists (select from pg_locks where not granted)", Boolean.class));
      return loser;
    });

    assertRefused(request.join(), "CONCURRENCY");
    assertThat(partyRepository.count()).isZero();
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

    assertThat(flight().getParty()).isNotNull();
    assertThat(bodyRepository.findAllById(List.of(colony, colonysMoon))).hasSize(2);
  }

  // Returns the id of the flight, which is the only one.
  private long send(MissionDto mission) {
    fixtures.actAs(alice);
    flightService.send(new SendFleetParamsDto(home, new EnumMap<>(Map.of(UnitKindDto.SMALL_CARGO, 5)), mission, 1,
        new CoordinatesDto(1, 1, 3, CoordinatesKindDto.PLANET), 10, new ResourcesDto(0, 0, 0), null));
    return flight().getId();
  }

  private Flight flight() {
    assertThat(flightRepository.count()).isEqualTo(1);
    return flightRepository.findAll().getFirst();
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
