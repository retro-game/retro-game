package com.github.retro_game.retro_game.service.impl;

import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.service.TechnologyService;

interface TechnologyServiceInternal extends EventHandler, TechnologyService {
  // Removes the entries that wait for the body. The running one stays, the event would finish the next one instead.
  void deleteWaitingEntries(Body body);
}
