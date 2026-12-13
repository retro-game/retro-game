package com.github.retro_game.retro_game.controller;

import com.github.retro_game.retro_game.controller.activity.Activity;
import com.github.retro_game.retro_game.dto.BodySettingsErrorDto;
import com.github.retro_game.retro_game.service.BodyService;
import com.github.retro_game.retro_game.service.UserService;
import com.github.retro_game.retro_game.service.exception.CannotDeleteLastPlanetException;
import com.github.retro_game.retro_game.service.exception.FlightsExistException;
import com.github.retro_game.retro_game.service.exception.TechnologyQueueEntryExistsException;
import com.github.retro_game.retro_game.service.exception.WrongBodyKindException;
import com.github.retro_game.retro_game.service.exception.WrongPasswordException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.validation.constraints.NotNull;

@Controller
@Validated
public class BodySettingsAbandon {
  private final BodyService bodyService;
  private final UserService userService;

  public BodySettingsAbandon(BodyService bodyService, UserService userService) {
    this.bodyService = bodyService;
    this.userService = userService;
  }

  @GetMapping("/body-settings/abandon")
  @PreAuthorize("hasPermission(#bodyId, 'ACCESS')")
  @Activity(bodies = "#bodyId")
  public String abandon(@RequestParam(name = "body") long bodyId,
                        @RequestParam(required = false) BodySettingsErrorDto error,
                        Model model) {
    model.addAttribute("bodyId", bodyId);
    model.addAttribute("ctx", userService.getCurrentUserContext(bodyId));
    model.addAttribute("error", error);
    return "body-settings-abandon";
  }

  @PostMapping("/body-settings/abandon")
  @PreAuthorize("hasPermission(#bodyId, 'ACCESS')")
  @Activity(bodies = "#bodyId")
  public String doAbandon(@RequestParam(name = "body") long bodyId,
                          @NotNull String password) {
    BodySettingsErrorDto error;
    try {
      long id = bodyService.abandonPlanet(bodyId, password);
      return "redirect:/overview?body=" + id;
    } catch (CannotDeleteLastPlanetException e) {
      error = BodySettingsErrorDto.CANNOT_DELETE_LAST_PLANET;
    } catch (FlightsExistException e) {
      error = BodySettingsErrorDto.FLIGHTS_EXIST;
    } catch (TechnologyQueueEntryExistsException e) {
      error = BodySettingsErrorDto.TECHNOLOGY_QUEUE_ENTRY_EXISTS;
    } catch (WrongBodyKindException e) {
      error = BodySettingsErrorDto.WRONG_BODY_KIND;
    } catch (WrongPasswordException e) {
      error = BodySettingsErrorDto.WRONG_PASSWORD;
    } catch (ConcurrencyFailureException e) {
      error = BodySettingsErrorDto.CONCURRENCY;
    }
    return "redirect:/body-settings/abandon?body=" + bodyId + "&error=" + error;
  }
}
