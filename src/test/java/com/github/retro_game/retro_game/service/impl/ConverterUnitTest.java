package com.github.retro_game.retro_game.service.impl;

import com.github.retro_game.retro_game.dto.*;
import com.github.retro_game.retro_game.entity.*;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

// Every value of an entity enum has its twin in the DTO enum, in the same order: some queries read
// a DTO enum by the stored ordinal.
class ConverterUnitTest {
  @Test
  void bodyType() {
    assertTwins(BodyType.values(), BodyTypeDto.values(), Converter::convert);
  }

  @Test
  void bodiesSortOrder() {
    assertTwins(BodiesSortOrder.values(), BodiesSortOrderDto.values(), Converter::convert);
    assertTwins(BodiesSortOrderDto.values(), BodiesSortOrder.values(), Converter::convert);
  }

  @Test
  void buildingKind() {
    assertTwins(BuildingKind.values(), BuildingKindDto.values(), Converter::convert);
    assertTwins(BuildingKindDto.values(), BuildingKind.values(), Converter::convert);
  }

  @Test
  void technologyKind() {
    assertTwins(TechnologyKind.values(), TechnologyKindDto.values(), Converter::convert);
    assertTwins(TechnologyKindDto.values(), TechnologyKind.values(), Converter::convert);
  }

  @Test
  void unitKind() {
    assertTwins(UnitKind.values(), UnitKindDto.values(), Converter::convert);
    assertTwins(UnitKindDto.values(), UnitKind.values(), Converter::convert);
  }

  @Test
  void coordinatesKind() {
    assertTwins(CoordinatesKind.values(), CoordinatesKindDto.values(), Converter::convert);
    assertTwins(CoordinatesKindDto.values(), CoordinatesKind.values(), Converter::convert);
  }

  @Test
  void mission() {
    assertTwins(Mission.values(), MissionDto.values(), Converter::convert);
    assertTwins(MissionDto.values(), Mission.values(), Converter::convert);
  }

  @Test
  void results() {
    assertTwins(BattleResult.values(), BattleResultDto.values(), Converter::convert);
    assertTwins(CombatResult.values(), CombatResultDto.values(), Converter::convert);
  }

  // Converted only as a part of their reports.
  @Test
  void reportKinds() {
    assertTwins(TransportKind.values(), TransportKindDto.values(), kind -> {
      var report = new TransportReport();
      report.setUser(new User());
      report.setKind(kind);
      report.setStartCoordinates(new Coordinates(1, 1, 1, CoordinatesKind.PLANET));
      report.setTargetCoordinates(new Coordinates(1, 1, 2, CoordinatesKind.PLANET));
      report.setResources(new Resources());
      return Converter.convert(report).kind();
    });
    assertTwins(OtherReportKind.values(), OtherReportKindDto.values(), kind -> {
      var report = new OtherReport();
      report.setKind(kind);
      report.setStartCoordinates(new Coordinates(1, 1, 1, CoordinatesKind.PLANET));
      report.setTargetCoordinates(new Coordinates(1, 1, 2, CoordinatesKind.PLANET));
      report.setResources(new Resources());
      return Converter.convert(report).getKind();
    });
  }

  private static <A extends Enum<A>, B extends Enum<B>> void assertTwins(A[] from, B[] to, Function<A, B> convert) {
    assertThat(from).extracting(Enum::name).containsExactly(Arrays.stream(to).map(Enum::name).toArray(String[]::new));
    assertThat(Arrays.stream(from).map(convert)).containsExactly(to);
  }
}
