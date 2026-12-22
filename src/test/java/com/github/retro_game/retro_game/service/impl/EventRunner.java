package com.github.retro_game.retro_game.service.impl;

import com.github.retro_game.retro_game.repository.EventRepository;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

// Handles stored events ahead of time, so that a test doesn't wait for a fleet, a building or a research.
// The clock doesn't move: what reads it, like a recall, still sees the real time.
public class EventRunner {
  private final BuildingsServiceInternal buildingsService;
  private final FlightServiceInternal flightService;
  private final TechnologyServiceInternal technologyService;
  private final EventRepository eventRepository;

  EventRunner(BuildingsServiceInternal buildingsService, FlightServiceInternal flightService,
              TechnologyServiceInternal technologyService, EventRepository eventRepository) {
    this.buildingsService = buildingsService;
    this.flightService = flightService;
    this.technologyService = technologyService;
    this.eventRepository = eventRepository;
  }

  // Handles the earliest event and returns its time.
  public Date runNext() {
    var event = eventRepository.findFirstByOrderByAtAscIdAsc()
        .orElseThrow(() -> new AssertionError("There is no event"));
    assertThat(event.getAt()).as("An event that is due belongs to the scheduler thread").isAfter(new Date());

    // The scheduler thread has no current user either.
    var context = SecurityContextHolder.getContext();
    SecurityContextHolder.clearContext();
    try {
      switch (event.getKind()) {
        case BUILDING_QUEUE -> buildingsService.handle(event);
        case TECHNOLOGY_QUEUE -> technologyService.handle(event);
        case FLIGHT -> flightService.handle(event);
        default -> throw new AssertionError("No handler for " + event.getKind());
      }
    } finally {
      SecurityContextHolder.setContext(context);
    }
    return event.getAt();
  }
}
