package com.github.retro_game.retro_game.cron;

import com.github.retro_game.retro_game.cache.StatisticsCache;
import com.github.retro_game.retro_game.dto.CoordinatesDto;
import com.github.retro_game.retro_game.dto.CoordinatesKindDto;
import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.PointsAndRankPairDto;
import com.github.retro_game.retro_game.dto.ResourcesDto;
import com.github.retro_game.retro_game.dto.SendFleetParamsDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.integration.IntegrationTest;
import com.github.retro_game.retro_game.service.FlightService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.EnumMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UpdateStatisticsTaskIntegrationTest extends IntegrationTest {
  @Autowired
  private UpdateStatisticsTask updateStatisticsTask;
  @Autowired
  private StatisticsCache statisticsCache;
  @Autowired
  private FlightService flightService;

  @Test
  void fleet_onBodiesAndInFlight() {
    var alice = fixtures.user("alice");
    var aliceMoon = moonWithSmallCargoes(alice, 1, 2);
    var bob = fixtures.user("bob");
    var bobMoon = moonWithSmallCargoes(bob, 2, 3);
    // Alice has as much at home as in flight.
    sendSmallCargo(alice, aliceMoon, 2);
    sendSmallCargo(bob, bobMoon, 1);

    ReflectionTestUtils.invokeMethod(updateStatisticsTask, "update");

    // 4 points for each small cargo.
    var aliceSummary = statisticsCache.getUserSummary(alice);
    assertThat(aliceSummary.fleet()).isEqualTo(new PointsAndRankPairDto(8, 2));
    assertThat(aliceSummary.overall()).isEqualTo(new PointsAndRankPairDto(8, 2));
    var bobSummary = statisticsCache.getUserSummary(bob);
    assertThat(bobSummary.fleet()).isEqualTo(new PointsAndRankPairDto(12, 1));
    assertThat(bobSummary.overall()).isEqualTo(new PointsAndRankPairDto(12, 1));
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
