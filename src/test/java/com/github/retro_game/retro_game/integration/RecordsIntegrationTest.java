package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.Record;
import com.github.retro_game.retro_game.entity.TechnologyKind;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.repository.RecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

public class RecordsIntegrationTest extends IntegrationTest {
  @Autowired
  private RecordRepository recordRepository;

  private long alice;
  private long planet;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice", user -> user.setTechnologies(Map.of(TechnologyKind.ENERGY_TECHNOLOGY, 3)));
    planet = fixtures.planet(alice, 1, 1, 1, body -> {
      body.setBuildings(Map.of(BuildingKind.SHIPYARD, 2));
      body.setUnits(Map.of(UnitKind.SMALL_CARGO, 5));
    });
    fixtures.planet(alice, 1, 1, 2, body -> body.setUnits(Map.of(UnitKind.SMALL_CARGO, 1)));
  }

  @Test
  public void share_eachBoxAlone() {
    assertShares("buildings", Map.of("BUILDING_SHIPYARD", 2L));
    assertShares("technologies", Map.of("TECHNOLOGY_ENERGY_TECHNOLOGY", 3L));
    assertShares("units", Map.of("UNIT_SMALL_CARGO", 6L));
    // The base production of two planets.
    assertShares("production", Map.of("PRODUCTION_METAL", 40L, "PRODUCTION_CRYSTAL", 20L, "PRODUCTION_DEUTERIUM", 0L));
    assertShares("other", Map.of("NUM_PLANETS", 2L, "PLANET_DIAMETER", 12800L));
  }

  private void assertShares(String box, Map<String, Long> expected) {
    recordRepository.deleteAll();
    assertThat(mvc.get().uri("/records/share").param("body", "" + planet).with(fixtures.signedIn(alice))).as(box)
        .hasStatusOk()
        .bodyText().contains("name=\"" + box + "\"");

    assertThat(mvc.post().uri("/records/share").param("body", "" + planet).param(box, "on")
        .with(fixtures.signedIn(alice)).with(csrf())).as(box)
        .hasRedirectedUrl("/records?body=" + planet);

    var records = recordRepository.findAll();
    assertThat(records.stream().collect(Collectors.toMap(Record::getKey, Record::getValue))).as(box)
        .isEqualTo(expected);
    assertThat(records).as(box).allSatisfy(record -> assertThat(record.getHolders()).containsExactly(alice));
    assertThat(mvc.get().uri("/records").param("body", "" + planet).with(fixtures.signedIn(alice))).as(box)
        .hasStatusOk()
        .bodyText().containsPattern("<td class=\"record-new\">[\\d,]+</td>\\s*<td>alice</td>");
  }
}
