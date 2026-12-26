package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.FlightEventDto;
import com.github.retro_game.retro_game.dto.FlightEventKindDto;
import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.Flight;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.service.FlightEventsService;
import com.github.retro_game.retro_game.service.FlightService;
import com.github.retro_game.retro_game.service.PartyService;
import com.github.retro_game.retro_game.service.PhalanxService;
import com.github.retro_game.retro_game.service.exception.BodyDoesNotExistException;
import com.github.retro_game.retro_game.service.exception.NotEnoughDeuteriumException;
import com.github.retro_game.retro_game.service.exception.TargetOutOfRangeException;
import org.assertj.core.api.AbstractStringAssert;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static com.github.retro_game.retro_game.dto.FlightEventKindDto.ARRIVING;
import static com.github.retro_game.retro_game.dto.FlightEventKindDto.HOLDING;
import static com.github.retro_game.retro_game.dto.FlightEventKindDto.RETURNING;
import static com.github.retro_game.retro_game.integration.Flights.NO_CARGO;
import static com.github.retro_game.retro_game.integration.Flights.assertResources;
import static com.github.retro_game.retro_game.integration.Flights.between;
import static com.github.retro_game.retro_game.integration.Flights.planetAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

// Who sees which flights, on the overview and with the phalanx. alice flies from her planet to bob's.
public class FlightEventsIntegrationTest extends IntegrationTest {
  private static final Map<UnitKindDto, Integer> CARGO = Map.of(UnitKindDto.SMALL_CARGO, 1);

  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private FlightEventsService flightEventsService;
  @Autowired
  private FlightService flightService;
  @Autowired
  private JdbcTemplate jdbcTemplate;
  @Autowired
  private PartyService partyService;
  @Autowired
  private PhalanxService phalanxService;

  private long alice;
  private long home;
  private long bob;
  private long target;
  private long carol;
  private long phalanx;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice", user -> user.setTechnologies(Map.of(TechnologyKind.COMPUTER_TECHNOLOGY, 5,
        TechnologyKind.IMPULSE_DRIVE, 1)));
    home = fixtures.planet(alice, 1, 1, 1, body -> {
      body.setResources(new Resources(1e6, 1e6, 1e6));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 10, UnitKind.INTERPLANETARY_MISSILE, 1));
    });
    bob = fixtures.user("bob");
    target = fixtures.planet(bob, 1, 1, 2);
    carol = fixtures.user("carol");
    phalanx = fixtures.moon(carol, 1, 4, 3, body -> {
      body.setBuildings(Map.of(BuildingKind.SENSOR_PHALANX, 2));
      body.setResources(new Resources(0, 0, 100000));
    });
    fixtures.rankEqually(alice, bob, carol);
  }

  @Test
  public void transport() {
    var flight = flights.send(home, MissionDto.TRANSPORT, planetAt(1, 1, 2), CARGO);

    assertThat(overview(alice, home)).containsExactly(event(flight, ARRIVING), event(flight, RETURNING));
    assertThat(overview(bob, target)).containsExactly(event(flight, ARRIVING));
    assertThat(overview(carol, phalanx)).isEmpty();
    assertThat(scan(1)).containsExactly(event(flight, ARRIVING), event(flight, RETURNING));
    assertThat(scan(2)).containsExactly(event(flight, ARRIVING));
    assertThatOverviewPage(alice, home).contains("Your fleet", "is arriving", "is returning", "Transport");
    assertThatOverviewPage(bob, target).contains("alice", "is arriving").doesNotContain("is returning");

    events.runNext();
    flights.letPass(between(flight.getDepartureAt(), flight.getArrivalAt()).plusMinutes(1));

    assertThat(overview(alice, home)).containsExactly(event(flight, RETURNING));
    assertThat(overview(bob, target)).isEmpty();
    assertThat(scan(1)).containsExactly(event(flight, RETURNING));
    assertThat(scan(2)).isEmpty();
  }

  @Test
  public void recalledTransport() {
    var flight = flights.send(home, MissionDto.TRANSPORT, planetAt(1, 1, 2), CARGO);
    flights.letPass(Duration.ofHours(1));
    fixtures.actAs(alice);
    flightService.recall(home, flight.getId());

    assertThat(overview(alice, home)).containsExactly(event(flight, RETURNING));
    assertThat(overview(bob, target)).isEmpty();
    assertThat(scan(1)).containsExactly(event(flight, RETURNING));
    assertThat(scan(2)).isEmpty();
  }

  // The phalanx shows a deployment only where it goes, and never one that was recalled.
  @Test
  public void deployment() {
    fixtures.planet(alice, 1, 1, 3);
    var flight = flights.send(home, MissionDto.DEPLOYMENT, planetAt(1, 1, 3), CARGO);

    assertThat(overview(alice, home)).containsExactly(event(flight, ARRIVING));
    assertThat(scan(1)).isEmpty();
    assertThat(scan(3)).containsExactly(event(flight, ARRIVING));

    flights.letPass(Duration.ofHours(1));
    fixtures.actAs(alice);
    flightService.recall(home, flight.getId());

    assertThat(overview(alice, home)).containsExactly(event(flight, RETURNING));
    assertThat(scan(1)).isEmpty();
    assertThat(scan(3)).isEmpty();
  }

  @Test
  public void hold() {
    var flight = flights.send(home, MissionDto.HOLD, planetAt(1, 1, 2), CARGO);

    assertThat(overview(alice, home))
        .containsExactly(event(flight, ARRIVING), event(flight, HOLDING), event(flight, RETURNING));
    assertThat(overview(bob, target)).containsExactly(event(flight, ARRIVING), event(flight, HOLDING));
    assertThat(scan(1)).containsExactly(event(flight, ARRIVING), event(flight, RETURNING));
    assertThat(scan(2)).containsExactly(event(flight, ARRIVING), event(flight, HOLDING));

    events.runNext();
    flights.letPass(between(flight.getDepartureAt(), flight.getArrivalAt()).plusMinutes(1));

    assertThat(overview(bob, target)).containsExactly(event(flight, HOLDING));
    assertThatOverviewPage(bob, target).contains("is holding on");
  }

  @Test
  public void missiles() {
    flightService.sendMissiles(home, planetAt(1, 1, 2), 1, UnitKindDto.ROCKET_LAUNCHER);
    var flight = flights.only();

    assertThat(overview(alice, home)).containsExactly(event(flight, ARRIVING));
    assertThat(overview(bob, target)).containsExactly(event(flight, ARRIVING));
  }

  // The members of a party see all of its fleets, in the order of their times.
  @Test
  public void party() {
    var attack = flights.send(home, MissionDto.ATTACK, planetAt(1, 1, 2), CARGO);
    var transport = flights.send(home, MissionDto.TRANSPORT, planetAt(1, 1, 2), CARGO, 8, NO_CARGO, null);
    fixtures.actAs(alice);
    var party = partyService.create(home, attack.getId());
    assertThat(overview(carol, phalanx)).isEmpty();
    fixtures.actAs(alice);
    partyService.invite(home, party, "carol");

    assertThat(overview(carol, phalanx)).containsExactly(event(attack, ARRIVING));
    assertThatOverviewPage(carol, phalanx).contains("/party?body=" + phalanx + "&amp;party=" + party);
    assertThat(overview(alice, home)).containsExactly(event(attack, ARRIVING), event(transport, ARRIVING),
        event(attack, RETURNING), event(transport, RETURNING));
    assertThat(overview(bob, target)).containsExactly(event(attack, ARRIVING), event(transport, ARRIVING));
  }

  @Test
  public void phalanx_fromThePage() {
    flights.send(home, MissionDto.TRANSPORT, planetAt(1, 1, 2), CARGO);

    assertThat(mvc.get().uri("/phalanx").param("body", "" + phalanx).param("galaxy", "1").param("system", "1")
        .param("position", "2").with(fixtures.signedIn(carol)))
        .hasStatusOk()
        .bodyText().contains("alice", "is arriving").doesNotContain("is returning");

    assertResources(body(phalanx), 0, 0, 95000);
  }

  // Level 2 reaches three systems.
  @Test
  public void phalanx_refused() {
    fixtures.planet(bob, 1, 8, 2);
    fixtures.planet(bob, 2, 4, 2);
    fixtures.actAs(carol);

    assertThatThrownBy(() -> phalanxService.scan(phalanx, 1, 8, 2)).isInstanceOf(TargetOutOfRangeException.class);
    assertThatThrownBy(() -> phalanxService.scan(phalanx, 2, 4, 2)).isInstanceOf(TargetOutOfRangeException.class);
    assertThatThrownBy(() -> phalanxService.scan(phalanx, 1, 1, 9)).isInstanceOf(BodyDoesNotExistException.class);
    assertResources(body(phalanx), 0, 0, 100000);
    jdbcTemplate.update("update bodies set deuterium = 4999 where id = ?", phalanx);
    assertThatThrownBy(() -> phalanxService.scan(phalanx, 1, 1, 2)).isInstanceOf(NotEnoughDeuteriumException.class);
  }

  private Body body(long id) {
    return bodyRepository.findById(id).orElseThrow();
  }

  private List<Tuple> overview(long user, long body) {
    fixtures.actAs(user);
    var shown = flightEventsService.getOverviewFlightEvents(body);
    assertThat(shown).allSatisfy(event -> assertThat(event.isOwn()).isEqualTo(event.getStartUserId() == user));
    return tuples(shown);
  }

  // carol looks at a planet in the first system.
  private List<Tuple> scan(int position) {
    fixtures.actAs(carol);
    return tuples(phalanxService.scan(phalanx, 1, 1, position));
  }

  // The time of an event is that of the stored flight.
  private List<Tuple> tuples(List<FlightEventDto> shown) {
    assertThat(shown).allSatisfy(event -> {
      var flight = flights.get(event.getId());
      var at = switch (event.getKind()) {
        case ARRIVING -> flight.getArrivalAt();
        case HOLDING -> flight.getHoldUntil();
        case RETURNING -> flight.getReturnAt();
      };
      assertThat(event.getAt()).isEqualTo(at);
    });
    return shown.stream().map(event -> tuple(event.getId(), event.getKind())).toList();
  }

  private static Tuple event(Flight flight, FlightEventKindDto kind) {
    return tuple(flight.getId(), kind);
  }

  private AbstractStringAssert<?> assertThatOverviewPage(long user, long body) {
    return assertThat(mvc.get().uri("/overview").param("body", "" + body).with(fixtures.signedIn(user)))
        .hasStatusOk()
        .bodyText();
  }
}
