package com.github.retro_game.retro_game.controller;

import com.github.retro_game.retro_game.controller.activity.Activity;
import com.github.retro_game.retro_game.dto.VacationErrorDto;
import com.github.retro_game.retro_game.service.UserService;
import com.github.retro_game.retro_game.service.exception.CannotDisableVacationModeException;
import com.github.retro_game.retro_game.service.exception.CannotEnableVacationModeException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class SettingsVacationModeController {
  private final UserService userService;

  public SettingsVacationModeController(UserService userService) {
    this.userService = userService;
  }

  @GetMapping("/settings/vacation-mode")
  @PreAuthorize("hasPermission(#bodyId, 'ACCESS')")
  @Activity(bodies = "#bodyId")
  public String vacationMode(@RequestParam(name = "body") long bodyId,
                             @RequestParam(required = false) VacationErrorDto error,
                             Model model) {
    var ctx = userService.getCurrentUserContext(bodyId);
    model.addAttribute("bodyId", bodyId);
    model.addAttribute("ctx", ctx);
    model.addAttribute("error", error);
    model.addAttribute("canEnable", userService.canEnableVacationMode());
    model.addAttribute("canDisable", userService.canDisableVacationMode());
    return "settings-vacation-mode";
  }

  private String perform(long bodyId, Runnable action) {
    VacationErrorDto error = null;
    try {
      action.run();
    } catch (CannotDisableVacationModeException e) {
      error = VacationErrorDto.CANNOT_DISABLE_VACATION_MODE;
    } catch (CannotEnableVacationModeException e) {
      error = VacationErrorDto.CANNOT_ENABLE_VACATION_MODE;
    } catch (ConcurrencyFailureException e) {
      error = VacationErrorDto.CONCURRENCY;
    }
    return "redirect:/settings/vacation-mode?body=" + bodyId + (error != null ? "&error=" + error : "");
  }

  @PostMapping("/settings/vacation-mode/enable")
  @PreAuthorize("hasPermission(#bodyId, 'ACCESS')")
  @Activity(bodies = "#bodyId")
  public String enableVacationMode(@RequestParam(name = "body") long bodyId) {
    return perform(bodyId, userService::enableVacationMode);
  }

  @PostMapping("/settings/vacation-mode/disable")
  @PreAuthorize("hasPermission(#bodyId, 'ACCESS')")
  @Activity(bodies = "#bodyId")
  public String disableVacationMode(@RequestParam(name = "body") long bodyId) {
    return perform(bodyId, userService::disableVacationMode);
  }
}
