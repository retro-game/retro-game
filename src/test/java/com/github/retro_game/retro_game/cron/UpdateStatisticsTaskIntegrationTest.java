package com.github.retro_game.retro_game.cron;

import com.github.retro_game.retro_game.cache.StatisticsCache;
import com.github.retro_game.retro_game.dto.CoordinatesDto;
import com.github.retro_game.retro_game.dto.CoordinatesKindDto;
import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.PointsAndRankPairDto;
import com.github.retro_game.retro_game.dto.ResourcesDto;
import com.github.retro_game.retro_game.dto.SendFleetParamsDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.ShipyardQueueEntry;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.integration.Fixtures;
import com.github.retro_game.retro_game.integration.IntegrationTest;
import com.github.retro_game.retro_game.service.FlightService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class UpdateStatisticsTaskIntegrationTest extends IntegrationTest {
  @Autowired
  private UpdateStatisticsTask updateStatisticsTask;
  @Autowired
  private StatisticsCache statisticsCache;
  @Autowired
  private FlightService flightService;
  @Autowired
  private JdbcTemplate jdbcTemplate;

  @Test
  void fleet_onBodiesAndInFlight() {
    var alice = fixtures.user("alice");
    var aliceMoon = moonWithSmallCargoes(alice, 1, 2);
    var bob = fixtures.user("bob");
    var bobMoon = moonWithSmallCargoes(bob, 2, 3);
    // Alice has as much at home as in flight.
    sendSmallCargo(alice, aliceMoon, 2);
    sendSmallCargo(bob, bobMoon, 1);

    updateStatistics();

    // 4 points for each small cargo.
    var aliceSummary = statisticsCache.getUserSummary(alice);
    assertThat(aliceSummary.fleet()).isEqualTo(new PointsAndRankPairDto(8, 2));
    assertThat(aliceSummary.overall()).isEqualTo(new PointsAndRankPairDto(8, 2));
    var bobSummary = statisticsCache.getUserSummary(bob);
    assertThat(bobSummary.fleet()).isEqualTo(new PointsAndRankPairDto(12, 1));
    assertThat(bobSummary.overall()).isEqualTo(new PointsAndRankPairDto(12, 1));
  }

  @Test
  void defense_finishedOnAPlanetNobodyOpened() {
    var alice = fixtures.user("alice");
    planetWithRocketLaunchersInQueue(alice, 1, 60, 50);

    updateStatistics();

    // 2 points for each finished rocket launcher.
    var summary = statisticsCache.getUserSummary(alice);
    assertThat(summary.defense()).isEqualTo(new PointsAndRankPairDto(100, 1));
    // And 2 for the shipyard.
    assertThat(summary.overall()).isEqualTo(new PointsAndRankPairDto(102, 1));
  }

  @Test
  void lostRace_skipsOnlyThatPlanet() {
    var alice = fixtures.user("alice");
    var alicePlanet = planetWithRocketLaunchersInQueue(alice, 1, 50, 50);
    var bob = fixtures.user("bob");
    planetWithRocketLaunchersInQueue(bob, 2, 50, 50);

    var update = fixtures.inTransaction(() -> {
      jdbcTemplate.update("update bodies set metal = 123 where id = ?", alicePlanet);
      var loser = CompletableFuture.runAsync(this::updateStatistics);
      awaitBlocked();
      return loser;
    });
    update.join();

    assertThat(statisticsCache.getUserSummary(alice).defense()).isEqualTo(new PointsAndRankPairDto(0, 2));
    assertThat(statisticsCache.getUserSummary(bob).defense()).isEqualTo(new PointsAndRankPairDto(100, 1));
    assertThat(jdbcTemplate.queryForObject("select metal from bodies where id = ?", Double.class, alicePlanet))
        .isEqualTo(123.0);
  }

  @Test
  void failure_leavesNoPartOfTheSnapshot() {
    var alice = fixtures.user("alice");
    // The overall statistics are the last ones.
    insertForTheNextSeconds("overall", alice);

    assertThatThrownBy(this::updateStatistics).isInstanceOf(DuplicateKeyException.class);

    for (var kind : List.of("buildings", "technologies", "fleet", "defense")) {
      assertThat(usersIn(kind)).as(kind).isEmpty();
    }
    assertThat(statisticsCache.getUserSummary(alice)).isNull();
  }

  @Test
  void userWhoJoinsMeanwhile_isInNoPartOfTheSnapshot() {
    var alice = fixtures.user("alice");

    var update = fixtures.inTransaction(() -> {
      // The update waits here, after the buildings, to see whether these rows stay.
      insertForTheNextSeconds("technologies", alice);
      var waiting = CompletableFuture.runAsync(this::updateStatistics);
      awaitBlocked();
      fixtures.user("bob");
      jdbcTemplate.update("delete from technologies_statistics");
      return waiting;
    });
    update.join();

    for (var kind : List.of("overall", "buildings", "technologies", "fleet", "defense")) {
      assertThat(usersIn(kind)).as(kind).containsExactly(alice);
    }
  }

  private void updateStatistics() {
    ReflectionTestUtils.invokeMethod(updateStatisticsTask, "update");
  }

  // Until the update waits for the transaction of the test.
  private void awaitBlocked() {
    await().atMost(Duration.ofSeconds(5)).until(() -> jdbcTemplate.queryForObject(
        "select exists (select from pg_locks where not granted)", Boolean.class));
  }

  // An update within these seconds can't insert its own row.
  private void insertForTheNextSeconds(String kind, long user) {
    jdbcTemplate.update("insert into " + kind + "_statistics select ?, date_trunc('second', now()) + i * interval" +
        " '1 second', 0, 1 from generate_series(0, 30) i", user);
  }

  private List<Long> usersIn(String kind) {
    return jdbcTemplate.queryForList("select user_id from " + kind + "_statistics", Long.class);
  }

  // Each takes 1.44 * 2000 / 3 seconds.
  private long planetWithRocketLaunchersInQueue(long user, int position, int count, int finished) {
    var startAt = Date.from(Fixtures.now().toInstant().minusSeconds(finished * 960L));
    return fixtures.planet(user, 1, 1, position, body -> {
      body.setBuildings(Map.of(BuildingKind.SHIPYARD, 2));
      body.setUpdatedAt(startAt);
      body.setShipyardStartAt(startAt);
      body.setShipyardQueue(List.of(new ShipyardQueueEntry(UnitKind.ROCKET_LAUNCHER, count)));
    });
  }

  private long moonWithSmallCargoes(long user, int position, int count) {
    return fixtures.moon(user, 1, 1, position, body -> {
      body.setResources(new Resources(10000, 10000, 10000));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, count));
    });
  }

  private void sendSmallCargo(long user, long body, int position) {
    fixtures.actAs(user);
    flightService.send(new SendFleetParamsDto(body, new EnumMap<>(Map.of(UnitKindDto.SMALL_CARGO, 1)),
        MissionDto.TRANSPORT, 1, new CoordinatesDto(1, 1, position, CoordinatesKindDto.MOON), 10,
        new ResourcesDto(1000, 0, 0), null));
  }
}
