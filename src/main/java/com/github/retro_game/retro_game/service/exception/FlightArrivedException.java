package com.github.retro_game.retro_game.service.exception;

public class FlightArrivedException extends ServiceException {
  public FlightArrivedException() {
    super("This flight has already reached its target");
  }
}
