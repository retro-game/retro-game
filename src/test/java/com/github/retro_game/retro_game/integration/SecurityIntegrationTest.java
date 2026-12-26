package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.entity.Resources;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

public class SecurityIntegrationTest extends IntegrationTest {
  private long alice;
  private long alicePlanet;
  private long bobPlanet;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice");
    alicePlanet = fixtures.planet(alice, 1, 1, 4, body -> body.setResources(new Resources(1e6, 1e6, 1e6)));
    bobPlanet = fixtures.planet(fixtures.user("bob"), 1, 1, 5);
  }

  @Test
  public void page_signedOut() {
    assertThat(mvc.get().uri("/overview").param("body", "" + alicePlanet))
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/");
  }

  @Test
  public void page_ownBody() {
    assertThat(mvc.get().uri("/overview").param("body", "" + alicePlanet).with(fixtures.signedIn(alice)))
        .hasStatusOk()
        .bodyText().contains("<title>Overview - Retro Game</title>");
  }

  @Test
  public void page_someoneElsesBody() {
    assertThat(mvc.get().uri("/overview").param("body", "" + bobPlanet).with(fixtures.signedIn(alice)))
        .hasStatus(HttpStatus.FORBIDDEN);
  }

  @Test
  public void queues_someoneElsesBody() {
    for (var path : List.of("/buildings/construct", "/buildings/destroy", "/shipyard/build",
        "/technologies/research")) {
      var kind = path.startsWith("/technologies") ? "ENERGY_TECHNOLOGY" :
          path.startsWith("/shipyard") ? "SMALL_CARGO" : "METAL_MINE";
      assertThat(mvc.post().uri(path).param("body", "" + bobPlanet).param("kind", kind).param("count", "1")
          .with(fixtures.signedIn(alice)).with(csrf()))
          .as(path)
          .hasStatus(HttpStatus.FORBIDDEN);
    }
    for (var queue : List.of("/buildings/", "/technologies/")) {
      for (var action : List.of("move-down", "move-up", "cancel")) {
        assertThat(mvc.post().uri(queue + action).param("body", "" + bobPlanet).param("sequence-number", "1")
            .with(fixtures.signedIn(alice)).with(csrf()))
            .as(queue + action)
            .hasStatus(HttpStatus.FORBIDDEN);
      }
    }
  }

  @Test
  public void flights_someoneElsesBody() {
    for (var path : List.of("/flights/send", "/flights/send-missiles", "/flights/recall", "/party/create",
        "/party/invite")) {
      assertThat(mvc.post().uri(path).param("body", "" + bobPlanet).param("mission", "TRANSPORT").param("galaxy", "1")
          .param("system", "1").param("position", "4").param("kind", "PLANET").param("factor", "10")
          .param("units[SMALL_CARGO]", "1").param("numMissiles", "1").param("mainTarget", "ROCKET_LAUNCHER")
          .param("flight", "1").param("party", "1").param("name", "alice")
          .with(fixtures.signedIn(alice)).with(csrf()))
          .as(path)
          .hasStatus(HttpStatus.FORBIDDEN);
    }
    assertThat(mvc.post().uri("/flights/send-probes").contentType(MediaType.APPLICATION_JSON)
        .content("{\"body\":" + bobPlanet + ",\"galaxy\":1,\"system\":1,\"position\":4,\"kind\":\"PLANET\"," +
            "\"count\":1}")
        .with(fixtures.signedIn(alice)))
        .hasStatus(HttpStatus.FORBIDDEN);
    for (var path : List.of("/flights", "/flights/send", "/flights/send-missiles", "/party", "/phalanx")) {
      assertThat(mvc.get().uri(path).param("body", "" + bobPlanet).param("party", "1").param("galaxy", "1")
          .param("system", "1").param("position", "4").with(fixtures.signedIn(alice)))
          .as(path)
          .hasStatus(HttpStatus.FORBIDDEN);
    }
  }

  @Test
  public void page_bodyThatDoesNotExist() {
    assertThat(mvc.get().uri("/overview").param("body", "" + (bobPlanet + 1000)).with(fixtures.signedIn(alice)))
        .hasStatus(HttpStatus.FORBIDDEN);
  }

  @Test
  public void adminPage_user() {
    assertThat(mvc.get().uri("/admin/").with(fixtures.signedIn(alice)))
        .hasStatus(HttpStatus.FORBIDDEN);
  }

  @Test
  public void adminPage_admin() {
    var root = fixtures.admin("root");
    assertThat(mvc.get().uri("/admin/").with(fixtures.signedIn(root)))
        .hasStatusOk();
  }

  @Test
  public void post_withoutCsrfToken() {
    assertThat(mvc.post().uri("/buildings/construct").param("body", "" + alicePlanet).param("kind", "METAL_MINE")
        .with(fixtures.signedIn(alice)))
        .hasStatus(HttpStatus.FORBIDDEN);
  }

  @Test
  public void post_withCsrfToken() {
    assertThat(mvc.post().uri("/buildings/construct").param("body", "" + alicePlanet).param("kind", "METAL_MINE")
        .with(fixtures.signedIn(alice)).with(csrf()))
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/buildings?body=" + alicePlanet);
  }

  @Test
  public void vacation_blocksTheGameButNotThePages() {
    var carol = fixtures.user("carol", user -> user.setVacationUntil(Fixtures.now()));
    var planet = fixtures.planet(carol, 1, 1, 6);
    for (var path : List.of("/body-settings/abandon", "/buildings/construct", "/flights/recall", "/flights/send",
        "/flights/send-missiles", "/flights/send-probes", "/jump-gate/jump", "/party/create", "/shipyard/build",
        "/technologies/research")) {
      assertThat(mvc.post().uri(path).param("body", "" + planet).with(fixtures.signedIn(carol)).with(csrf()))
          .as(path)
          .hasStatus(HttpStatus.FORBIDDEN);
    }
    assertThat(mvc.get().uri("/phalanx").param("body", "" + planet).with(fixtures.signedIn(carol)))
        .hasStatus(HttpStatus.FORBIDDEN);
    assertThat(mvc.get().uri("/buildings").param("body", "" + planet).with(fixtures.signedIn(carol)))
        .hasStatusOk();
  }

  @Test
  public void signIn_rightPassword() {
    var signIn = mvc.post().uri("/").param("email", Fixtures.email("alice")).param("password", Fixtures.PASSWORD)
        .with(csrf()).exchange();
    assertThat(signIn)
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/overview?body=" + alicePlanet);

    // The session cookie is enough from now on.
    var session = signIn.getResponse().getCookie("s");
    assertThat(session).isNotNull();
    assertThat(mvc.get().uri("/overview").param("body", "" + alicePlanet).cookie(session))
        .hasStatusOk();
  }

  @Test
  public void signIn_wrongPassword() {
    assertThat(mvc.post().uri("/").param("email", Fixtures.email("alice")).param("password", "wrong").with(csrf()))
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/?error");
  }
}
