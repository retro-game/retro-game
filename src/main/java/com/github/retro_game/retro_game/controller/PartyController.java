package com.github.retro_game.retro_game.controller;

import com.github.retro_game.retro_game.controller.activity.Activity;
import com.github.retro_game.retro_game.controller.form.InviteToPartyForm;
import com.github.retro_game.retro_game.dto.FlightErrorDto;
import com.github.retro_game.retro_game.service.PartyService;
import com.github.retro_game.retro_game.service.UserService;
import com.github.retro_game.retro_game.service.exception.FlightAlreadyRecalledException;
import com.github.retro_game.retro_game.service.exception.FlightArrivedException;
import com.github.retro_game.retro_game.service.exception.FlightDoesNotExistException;
import com.github.retro_game.retro_game.service.exception.PartyDoesNotExistException;
import com.github.retro_game.retro_game.service.exception.PartyExistsException;
import com.github.retro_game.retro_game.service.exception.UnauthorizedFlightAccessException;
import com.github.retro_game.retro_game.service.exception.UnauthorizedPartyAccessException;
import com.github.retro_game.retro_game.service.exception.UserDoesNotExistException;
import com.github.retro_game.retro_game.service.exception.WrongMissionException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import jakarta.validation.Valid;

@Controller
public class PartyController {
  private final PartyService partyService;
  private final UserService userService;

  public PartyController(PartyService partyService, UserService userService) {
    this.partyService = partyService;
    this.userService = userService;
  }

  @GetMapping("/party")
  @PreAuthorize("hasPermission(#bodyId, 'ACCESS')")
  @Activity(bodies = "#bodyId")
  public String party(@RequestParam(name = "body") long bodyId, @RequestParam(name = "party") long partyId,
                      @RequestParam(required = false) FlightErrorDto error, Model model) {
    model.addAttribute("bodyId", bodyId);
    model.addAttribute("error", error);
    model.addAttribute("ctx", userService.getCurrentUserContext(bodyId));
    try {
      model.addAttribute("party", partyService.get(bodyId, partyId));
    } catch (PartyDoesNotExistException | UnauthorizedPartyAccessException e) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    return "party";
  }

  @PostMapping("/party/create")
  @PreAuthorize("hasPermission(#bodyId, 'ACCESS')")
  @Activity(bodies = "#bodyId")
  public String create(@RequestParam(name = "body") long bodyId, @RequestParam(name = "flight") long flightId) {
    FlightErrorDto error;
    try {
      long partyId = partyService.create(bodyId, flightId);
      return "redirect:/party?body=" + bodyId + "&party=" + partyId;
    } catch (FlightAlreadyRecalledException e) {
      error = FlightErrorDto.FLIGHT_ALREADY_RECALLED;
    } catch (FlightArrivedException e) {
      error = FlightErrorDto.FLIGHT_ARRIVED;
    } catch (FlightDoesNotExistException e) {
      error = FlightErrorDto.FLIGHT_DOES_NOT_EXIST;
    } catch (PartyExistsException e) {
      error = FlightErrorDto.PARTY_EXISTS;
    } catch (UnauthorizedFlightAccessException e) {
      error = FlightErrorDto.UNAUTHORIZED_FLIGHT_ACCESS;
    } catch (WrongMissionException e) {
      error = FlightErrorDto.WRONG_MISSION;
    } catch (ConcurrencyFailureException e) {
      error = FlightErrorDto.CONCURRENCY;
    }
    return "redirect:/flights?body=" + bodyId + "&error=" + error;
  }

  @PostMapping("/party/invite")
  @PreAuthorize("hasPermission(#form.body, 'ACCESS')")
  @Activity(bodies = "#form.body")
  public String invite(@Valid InviteToPartyForm form) {
    var page = "redirect:/party?body=" + form.getBody() + "&party=" + form.getParty();
    try {
      partyService.invite(form.getBody(), form.getParty(), form.getName());
      return page;
    } catch (PartyDoesNotExistException e) {
      // The party has no page to show the error on.
      return "redirect:/flights?body=" + form.getBody() + "&error=" + FlightErrorDto.PARTY_DOES_NOT_EXIST;
    } catch (UnauthorizedPartyAccessException e) {
      return page + "&error=" + FlightErrorDto.UNAUTHORIZED_PARTY_ACCESS;
    } catch (UserDoesNotExistException e) {
      return page + "&error=" + FlightErrorDto.USER_DOES_NOT_EXIST;
    } catch (ConcurrencyFailureException e) {
      return page + "&error=" + FlightErrorDto.CONCURRENCY;
    }
  }
}
