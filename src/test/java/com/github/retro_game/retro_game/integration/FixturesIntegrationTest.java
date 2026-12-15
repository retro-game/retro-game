package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

public class FixturesIntegrationTest extends IntegrationTest {
  @Autowired
  private Environment environment;
  @Autowired
  private JdbcTemplate jdbcTemplate;
  @Autowired
  private UserService userService;

  @Test
  public void gameSettings_arePinned() {
    assertThat(environment.getProperty("retro-game.fleet-speed")).isEqualTo("1");
    assertThat(environment.getProperty("retro-game.production-speed")).isEqualTo("1");
  }

  @Test
  public void wipe_emptiesEveryTable() {
    var alice = fixtures.user("alice");
    fixtures.planet(alice, 1, 1, 4);
    fixtures.moon(alice, 1, 1, 4);

    fixtures.wipe();

    var tables = jdbcTemplate.queryForList("select quote_ident(table_name) from information_schema.tables" +
        " where table_schema = 'public' and table_type = 'BASE TABLE'", String.class);
    assertThat(tables).contains("users", "bodies", "events", "overall_statistics");
    for (var table : tables) {
      assertThat(jdbcTemplate.queryForObject("select count(*) from " + table, Long.class)).as(table).isZero();
    }
    // Ids are not reused.
    assertThat(fixtures.user("alice")).isGreaterThan(alice);
  }

  @Test
  public void planetAndMoon_openForTheirOwner() {
    var alice = fixtures.user("alice");
    var planet = fixtures.planet(alice, 1, 1, 4);
    var moon = fixtures.moon(alice, 1, 1, 4);

    assertThat(mvc.get().uri("/overview").param("body", "" + planet).with(fixtures.signedIn(alice)))
        .hasStatusOk();
    assertThat(mvc.get().uri("/overview").param("body", "" + moon).with(fixtures.signedIn(alice)))
        .hasStatusOk();
  }

  @Test
  public void actAs_makesTheUserTheCurrentOne() {
    var alice = fixtures.user("alice");
    var planet = fixtures.planet(alice, 1, 1, 4);

    fixtures.actAs(alice);

    assertThat(userService.getCurrentUserContext(planet)).isNotNull();
  }
}
