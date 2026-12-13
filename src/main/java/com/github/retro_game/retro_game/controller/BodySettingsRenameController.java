package com.github.retro_game.retro_game.controller;

import com.github.retro_game.retro_game.controller.activity.Activity;
import com.github.retro_game.retro_game.dto.BodySettingsErrorDto;
import com.github.retro_game.retro_game.service.BodyService;
import com.github.retro_game.retro_game.service.UserService;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Controller
@Validated
public class BodySettingsRenameController {
  private final BodyService bodyService;
  private final UserService userService;

  public BodySettingsRenameController(BodyService bodyService, UserService userService) {
    this.bodyService = bodyService;
    this.userService = userService;
  }

  @GetMapping("/body-settings/rename")
  @PreAuthorize("hasPermission(#bodyId, 'ACCESS')")
  @Activity(bodies = "#bodyId")
  public String rename(@RequestParam(name = "body") long bodyId,
                       @RequestParam(required = false) BodySettingsErrorDto error,
                       Model model) {
    model.addAttribute("bodyId", bodyId);
    model.addAttribute("ctx", userService.getCurrentUserContext(bodyId));
    model.addAttribute("error", error);
    return "body-settings-rename";
  }

  @PostMapping("/body-settings/rename")
  @PreAuthorize("hasPermission(#bodyId, 'ACCESS')")
  @Activity(bodies = "#bodyId")
  public String doRename(@RequestParam(name = "body") long bodyId,
                         @RequestParam @NotNull @Size(min = 1, max = 16) @Pattern(regexp = "^[0-9A-Za-z\\-._]+( ?[0-9A-Za-z\\-._])*$") String name) {
    try {
      bodyService.rename(bodyId, name);
    } catch (ConcurrencyFailureException e) {
      return "redirect:/body-settings/rename?body=" + bodyId + "&error=" + BodySettingsErrorDto.CONCURRENCY;
    }
    return "redirect:/overview?body=" + bodyId;
  }
}
