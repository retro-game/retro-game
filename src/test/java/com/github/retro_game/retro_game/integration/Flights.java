package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.CoordinatesDto;
import com.github.retro_game.retro_game.dto.CoordinatesKindDto;
import com.github.retro_game.retro_game.dto.MissionDto;
import com.github.retro_game.retro_game.dto.ResourcesDto;
import com.github.retro_game.retro_game.dto.SendFleetParamsDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.Flight;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.repository.FlightRepository;
import com.github.retro_game.retro_game.service.FlightService;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Duration;
import java.util.Date;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

// What the tests of flights share.
public class Flights {
  public static final ResourcesDto NO_CARGO = new ResourcesDto(0, 0, 0);

  private final FlightService flightService;
  private final FlightRepository flightRepository;
  private final Fixtures fixtures;
  private final JdbcTemplate jdbcTemplate;

  public Flights(FlightService flightService, FlightRepository flightRepository, Fixtures fixtures,
                 JdbcTemplate jdbcTemplate) {
    this.flightService = flightService;
    this.flightRepository = flightRepository;
    this.fixtures = fixtures;
    this.jdbcTemplate = jdbcTemplate;
  }

  public static CoordinatesDto planetAt(int galaxy, int system, int position) {
    return new CoordinatesDto(galaxy, system, position, CoordinatesKindDto.PLANET);
  }

  public static CoordinatesDto moonAt(int galaxy, int system, int position) {
    return new CoordinatesDto(galaxy, system, position, CoordinatesKindDto.MOON);
  }

  public static void assertResources(Body body, double metal, double crystal, double deuterium) {
    assertResources(body.getResources(), metal, crystal, deuterium);
  }

  public static void assertResources(Resources resources, double metal, double crystal, double deuterium) {
    assertThat(resources).usingRecursiveComparison().isEqualTo(new Resources(metal, crystal, deuterium));
  }

  public static Duration between(Date from, Date to) {
    return Duration.between(from.toInstant(), to.toInstant());
  }

  // At full speed and without cargo.
  public Flight send(long body, MissionDto mission, CoordinatesDto target, Map<UnitKindDto, Integer> units) {
    return send(body, mission, target, units, 10, NO_CARGO, null);
  }

  // With an hour to hold.
  public Flight send(long body, MissionDto mission, CoordinatesDto target, Map<UnitKindDto, Integer> units, int factor,
                     ResourcesDto cargo, Long party) {
    flightService.send(new SendFleetParamsDto(body, new EnumMap<>(units), mission, 1, target, factor, cargo, party));
    return last();
  }

  public Flight get(long id) {
    return flightRepository.findById(id).orElseThrow();
  }

  public Flight last() {
    return flightRepository.findAll(Sort.by("id")).getLast();
  }

  // The only flight there is.
  public Flight only() {
    assertThat(flightRepository.count()).isEqualTo(1);
    return last();
  }

  // Moves the flights and their events into the past, as if the time had passed.
  public void letPass(Duration time) {
    var seconds = time.toSeconds();
    jdbcTemplate.update("update flights set departure_at = departure_at - make_interval(secs => ?)," +
        " arrival_at = arrival_at - make_interval(secs => ?), hold_until = hold_until - make_interval(secs => ?)," +
        " return_at = return_at - make_interval(secs => ?)", seconds, seconds, seconds, seconds);
    jdbcTemplate.update("update events set at = at - make_interval(secs => ?)", seconds);
  }

  // The answer to a request that has read the row when another transaction writes it.
  public MvcTestResult loseRace(String table, long id, Supplier<MvcTestResult> request) {
    // Nothing changes, but the row is written.
    return loseRace("update " + table + " set metal = metal where id = " + id, request);
  }

  // The same with the other transaction's statement.
  public MvcTestResult loseRace(String update, Supplier<MvcTestResult> request) {
    return fixtures.inTransaction(() -> {
      jdbcTemplate.update(update);
      var loser = CompletableFuture.supplyAsync(request);
      // It waits to write the row.
      await().atMost(Duration.ofSeconds(5)).until(() -> jdbcTemplate.queryForObject(
          "select exists (select from pg_locks where not granted)", Boolean.class));
      return loser;
    }).join();
  }
}
