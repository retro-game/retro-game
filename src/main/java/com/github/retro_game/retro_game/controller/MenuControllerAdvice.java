package com.github.retro_game.retro_game.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.util.ServletRequestPathUtils;

@ControllerAdvice
public class MenuControllerAdvice {
  @ModelAttribute("currentPath")
  public String currentPath(HttpServletRequest request) {
    return ServletRequestPathUtils.getCachedPathValue(request);
  }
}
