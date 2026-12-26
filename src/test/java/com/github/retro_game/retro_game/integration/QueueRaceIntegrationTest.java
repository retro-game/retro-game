package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.BuildingKindDto;
import com.github.retro_game.retro_game.dto.TechnologyKindDto;
import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.service.BuildingsService;
import com.github.retro_game.retro_game.service.TechnologyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// A request that reads a planet while another transaction changes it must be refused, or it would write back the
// resources that the other one has spent.
public class QueueRaceIntegrationTest extends IntegrationTest {
  @Autowired
  private BuildingsService buildingsService;
  @Autowired
  private TechnologyService technologyService;
  @Autowired
  private JdbcTemplate jdbcTemplate;

  private long alice;
  private long planet;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice");
    planet = fixtures.planet(alice, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.METAL_MINE, 1, BuildingKind.RESEARCH_LAB, 1, BuildingKind.SHIPYARD, 1));
      body.setResources(new Resources(1e6, 1e6, 1e6));
    });
  }

  @Test
  public void lostRace_isRefused() {
    assertLosesTheRace("/buildings/construct", "kind", "METAL_MINE");
    assertLosesTheRace("/buildings/destroy", "kind", "METAL_MINE");
    assertLosesTheRace("/technologies/research", "kind", "ENERGY_TECHNOLOGY");
    assertLosesTheRace("/shipyard/build", "kind", "ROCKET_LAUNCHER");

    fixtures.actAs(alice);
    buildingsService.construct(planet, BuildingKindDto.METAL_MINE);
    buildingsService.construct(planet, BuildingKindDto.CRYSTAL_MINE);
    technologyService.research(planet, TechnologyKindDto.ENERGY_TECHNOLOGY);
    technologyService.research(planet, TechnologyKindDto.COMPUTER_TECHNOLOGY);
    for (var page : List.of("/buildings", "/technologies")) {
      assertLosesTheRace(page + "/move-down", "sequence-number", "1");
      assertLosesTheRace(page + "/move-up", "sequence-number", "2");
      assertLosesTheRace(page + "/cancel", "sequence-number", "1");
    }
  }

  private void assertLosesTheRace(String path, String parameter, String value) {
    var before = state();

    var request = fixtures.inTransaction(() -> {
      // Nothing changes, but the row is written.
      jdbcTemplate.update("update bodies set metal = metal where id = ?", planet);
      var loser = CompletableFuture.supplyAsync(() -> mvc.post().uri(path).param("body", "" + planet)
          .param(parameter, value).param("count", "1").with(fixtures.signedIn(alice)).with(csrf()).exchange());
      // It has read the planet and waits to write it.
      await(path).atMost(Duration.ofSeconds(5)).until(() -> jdbcTemplate.queryForObject(
          "select exists (select from pg_locks where not granted)", Boolean.class));
      return loser;
    });

    assertThat(request.join()).as(path)
        .hasRedirectedUrl(path.substring(0, path.lastIndexOf('/')) + "?body=" + planet + "&error=CONCURRENCY");
    assertThat(state()).as(path).isEqualTo(before);
  }

  // Whatever a queue request may change.
  private Map<String, Object> state() {
    return jdbcTemplate.queryForMap("select b.metal, b.crystal, b.deuterium, b.building_queue::text," +
        " b.shipyard_queue::text, b.shipyard_start_at, u.technology_queue::text," +
        " (select string_agg(e::text, ' ' order by e.id) from events e) as events" +
        " from bodies b join users u on u.id = b.user_id");
  }
}
