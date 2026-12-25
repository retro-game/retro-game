package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.dto.BuildingKindDto;
import com.github.retro_game.retro_game.dto.TechnologyKindDto;
import com.github.retro_game.retro_game.dto.UnitKindDto;
import com.github.retro_game.retro_game.dto.VacationErrorDto;
import com.github.retro_game.retro_game.entity.BuildingKind;
import com.github.retro_game.retro_game.entity.Event;
import com.github.retro_game.retro_game.entity.EventKind;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.ShipyardQueueEntry;
import com.github.retro_game.retro_game.entity.UnitKind;
import com.github.retro_game.retro_game.entity.User;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.EventRepository;
import com.github.retro_game.retro_game.repository.UserRepository;
import com.github.retro_game.retro_game.service.BuildingsService;
import com.github.retro_game.retro_game.service.ShipyardService;
import com.github.retro_game.retro_game.service.TechnologyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

// Vacation mode can't start while a queue of the user runs, on whatever planet.
public class VacationModeIntegrationTest extends IntegrationTest {
  @Autowired
  private BuildingsService buildingsService;
  @Autowired
  private ShipyardService shipyardService;
  @Autowired
  private TechnologyService technologyService;
  @Autowired
  private BodyRepository bodyRepository;
  @Autowired
  private EventRepository eventRepository;
  @Autowired
  private UserRepository userRepository;

  private long alice;
  private long home;
  private long colony;

  @BeforeEach
  public void setUp() {
    alice = fixtures.user("alice");
    home = fixtures.planet(alice, 1, 1, 1);
    colony = fixtures.planet(alice, 1, 1, 2, body -> {
      body.setBuildings(Map.of(BuildingKind.RESEARCH_LAB, 1, BuildingKind.SHIPYARD, 1));
      body.setResources(new Resources(1e6, 1e6, 1e6));
    });
    fixtures.actAs(alice);
  }

  @Test
  public void enable_refusedDuringAConstruction() {
    buildingsService.construct(colony, BuildingKindDto.METAL_MINE);

    assertEnableRefused();
  }

  @Test
  public void enable_refusedDuringAResearch() {
    technologyService.research(colony, TechnologyKindDto.ENERGY_TECHNOLOGY);

    assertEnableRefused();
  }

  @Test
  public void enable_refusedWhileAShipyardWorks() {
    shipyardService.build(colony, UnitKindDto.ROCKET_LAUNCHER, 1);

    assertEnableRefused();
  }

  // The user hasn't opened the colony since its shipyard finished.
  @Test
  public void enable_afterAShipyardHasFinished() {
    var before = Date.from(Fixtures.now().toInstant().minus(Duration.ofHours(10)));
    fixtures.inTransaction(() -> {
      var body = bodyRepository.findById(colony).orElseThrow();
      body.setUpdatedAt(before);
      body.setShipyardStartAt(before);
      body.setShipyardQueue(List.of(new ShipyardQueueEntry(UnitKind.ROCKET_LAUNCHER, 1)));
    });

    assertEnabled();
    var body = bodyRepository.findById(colony).orElseThrow();
    assertThat(body.getUnitsCount(UnitKind.ROCKET_LAUNCHER)).isEqualTo(1);
    assertThat(body.getShipyardQueue()).isEmpty();
  }

  // The research of another user, whose id is that of alice's planet.
  @Test
  public void enable_duringAResearchOfSomeoneElse() {
    var at = Date.from(Fixtures.now().toInstant().plus(Duration.ofHours(1)));
    fixtures.inTransaction(() -> eventRepository.save(new Event(0, at, EventKind.TECHNOLOGY_QUEUE, home)));

    assertEnabled();
  }

  @Test
  public void disable_refusedTooEarly() {
    assertEnabled();
    var until = user().getVacationUntil();

    assertThat(page()).hasStatusOk().bodyText().contains("<button disabled=\"disabled\">Disable</button>");
    assertThat(post("disable")).hasRedirectedUrl(
        "/settings/vacation-mode?body=" + home + "&error=" + VacationErrorDto.CANNOT_DISABLE_VACATION_MODE);
    assertThat(user().getVacationUntil()).isEqualTo(until);

    fixtures.inTransaction(() -> user().setVacationUntil(Fixtures.now()));
    assertThat(post("disable")).hasRedirectedUrl("/settings/vacation-mode?body=" + home);
    assertThat(user().getVacationUntil()).isNull();
  }

  @Test
  public void errors_haveAMessage() {
    for (var error : VacationErrorDto.values()) {
      assertThat(mvc.get().uri("/settings/vacation-mode").param("body", "" + home).param("error", error.name())
          .with(fixtures.signedIn(alice)))
          .hasStatusOk()
          .bodyText().contains("<td class=\"error\">").doesNotContain("??");
    }
  }

  private void assertEnableRefused() {
    assertThat(page()).hasStatusOk().bodyText().contains("<button disabled=\"disabled\">Enable</button>");
    assertThat(post("enable")).hasRedirectedUrl(
        "/settings/vacation-mode?body=" + home + "&error=" + VacationErrorDto.CANNOT_ENABLE_VACATION_MODE);
    assertThat(user().getVacationUntil()).isNull();
  }

  private void assertEnabled() {
    assertThat(page()).hasStatusOk().bodyText().contains("<button>Enable</button>");
    assertThat(post("enable")).hasRedirectedUrl("/settings/vacation-mode?body=" + home);
    assertThat(user().getVacationUntil()).isAfter(Date.from(Fixtures.now().toInstant().plus(Duration.ofHours(47))));
  }

  private MvcTestResult page() {
    return mvc.get().uri("/settings/vacation-mode").param("body", "" + home).with(fixtures.signedIn(alice)).exchange();
  }

  private MvcTestResult post(String action) {
    return mvc.post().uri("/settings/vacation-mode/" + action).param("body", "" + home)
        .with(fixtures.signedIn(alice)).with(csrf()).exchange();
  }

  private User user() {
    return userRepository.findById(alice).orElseThrow();
  }
}
