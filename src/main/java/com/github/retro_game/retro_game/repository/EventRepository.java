package com.github.retro_game.retro_game.repository;

import com.github.retro_game.retro_game.entity.Event;
import com.github.retro_game.retro_game.entity.EventKind;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public interface EventRepository extends JpaRepository<Event, Long> {
  boolean existsByKindInAndParamIn(Collection<EventKind> kinds, Collection<Long> params);

  List<Event> findByKindAndParamIn(EventKind kind, Collection<Long> params);

  Optional<Event> findFirstByKindAndParam(EventKind kind, long param);

  Optional<Event> findFirstByOrderByAtAscIdAsc();

  // The scheduler reads an event before its handler's transaction begins. Returns the stored event, unless a request
  // has deleted or changed it since then.
  default Optional<Event> findUnchanged(Event event) {
    return findById(event.getId())
        .filter(stored -> stored.getAt().getTime() == event.getAt().getTime() &&
            Objects.equals(stored.getParam(), event.getParam()));
  }
}
