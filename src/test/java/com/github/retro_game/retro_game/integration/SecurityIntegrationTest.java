package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.entity.Resources;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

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
