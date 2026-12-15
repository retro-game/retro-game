package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.cache.CacheObserver;
import com.github.retro_game.retro_game.entity.BodiesSortOrder;
import com.github.retro_game.retro_game.entity.Body;
import com.github.retro_game.retro_game.entity.BodyType;
import com.github.retro_game.retro_game.entity.Coordinates;
import com.github.retro_game.retro_game.entity.CoordinatesKind;
import com.github.retro_game.retro_game.entity.ProductionFactors;
import com.github.retro_game.retro_game.entity.Resources;
import com.github.retro_game.retro_game.entity.User;
import com.github.retro_game.retro_game.entity.UserFlag;
import com.github.retro_game.retro_game.entity.UserRole;
import com.github.retro_game.retro_game.repository.BodyRepository;
import com.github.retro_game.retro_game.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Collections;
import java.util.Date;
import java.util.function.Consumer;
import java.util.function.Supplier;

// Test data. Everything is committed.
public class Fixtures {
  public static final String PASSWORD = "correct horse battery";
  // The lowest cost, to keep the tests fast.
  private static final String PASSWORD_HASH = new BCryptPasswordEncoder(4).encode(PASSWORD);

  private final String defaultLanguage;
  private final String defaultSkin;
  private final UserRepository userRepository;
  private final BodyRepository bodyRepository;
  private final UserDetailsService userDetailsService;
  private final CacheObserver cacheObserver;
  private final JdbcTemplate jdbcTemplate;
  private final TransactionTemplate transactionTemplate;
  private String truncateStatement;

  public Fixtures(@Value("${retro-game.default-language}") String defaultLanguage,
                  @Value("${retro-game.default-skin}") String defaultSkin,
                  UserRepository userRepository,
                  BodyRepository bodyRepository,
                  UserDetailsService userDetailsService,
                  CacheObserver cacheObserver,
                  JdbcTemplate jdbcTemplate,
                  PlatformTransactionManager transactionManager) {
    this.defaultLanguage = defaultLanguage;
    this.defaultSkin = defaultSkin;
    this.userRepository = userRepository;
    this.bodyRepository = bodyRepository;
    this.userDetailsService = userDetailsService;
    this.cacheObserver = cacheObserver;
    this.jdbcTemplate = jdbcTemplate;
    // Commits even when the test itself is transactional.
    this.transactionTemplate = new TransactionTemplate(transactionManager);
    this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  public static String email(String name) {
    return name + "@example.invalid";
  }

  // Whole seconds, as the application stores them.
  public static Date now() {
    return Date.from(Instant.ofEpochSecond(Instant.now().getEpochSecond()));
  }

  // Empties every table. Ids are not reset, the caches are keyed by them.
  public void wipe() {
    SecurityContextHolder.clearContext();
    inTransaction(() -> {
      if (truncateStatement == null) {
        var tables = jdbcTemplate.queryForList("select quote_ident(table_name) from information_schema.tables" +
            " where table_schema = 'public' and table_type = 'BASE TABLE'", String.class);
        truncateStatement = "truncate " + String.join(", ", tables);
      }
      jdbcTemplate.execute(truncateStatement);
    });
  }

  public <T> T inTransaction(Supplier<T> block) {
    return transactionTemplate.execute(status -> block.get());
  }

  public void inTransaction(Runnable block) {
    transactionTemplate.executeWithoutResult(status -> block.run());
  }

  public long user(String name) {
    return user(name, user -> {
    });
  }

  public long admin(String name) {
    return user(name, user -> user.setRoles(UserRole.USER | UserRole.ADMIN));
  }

  // The setup runs before the user is saved.
  public long user(String name, Consumer<User> setup) {
    return inTransaction(() -> {
      var now = now();
      var user = new User();
      user.setName(name);
      user.setEmail(email(name));
      user.setPassword(PASSWORD_HASH);
      user.setRoles(UserRole.USER);
      user.setPrivateReceivedMessagesSeenAt(now);
      user.setAllianceMessagesSeenAt(now);
      user.setBroadcastMessagesSeenAt(now);
      user.setCombatReportsSeenAt(now);
      user.setEspionageReportsSeenAt(now);
      user.setHarvestReportsSeenAt(now);
      user.setTransportReportsSeenAt(now);
      user.setOtherReportsSeenAt(now);
      user.setLanguage(defaultLanguage);
      user.setSkin(defaultSkin);
      user.setBodiesSortOrder(BodiesSortOrder.EMERGENCE);
      user.setBodiesSortDirection(Sort.Direction.ASC);
      user.setNumProbes(1);
      user.setFlags(UserFlag.NUMBER_INPUT_SCROLLING | UserFlag.SHOW_NEW_MESSAGES_IN_OVERVIEW |
          UserFlag.SHOW_NEW_REPORTS_IN_OVERVIEW);
      user.setForcedVacation(false);
      user.setTechnologies(Collections.emptyMap());
      user.setTechnologyQueue(Collections.emptySortedMap());
      setup.accept(user);
      return userRepository.save(user).getId();
    });
  }

  // An empty planet, the same every time.
  public long planet(long userId, int galaxy, int system, int position) {
    return planet(userId, galaxy, system, position, body -> {
    });
  }

  // The setup runs before the body is saved.
  public long planet(long userId, int galaxy, int system, int position, Consumer<Body> setup) {
    var coordinates = new Coordinates(galaxy, system, position, CoordinatesKind.PLANET);
    return body(userId, coordinates, "Planet", BodyType.JUNGLE, setup);
  }

  public long moon(long userId, int galaxy, int system, int position) {
    return moon(userId, galaxy, system, position, body -> {
    });
  }

  public long moon(long userId, int galaxy, int system, int position, Consumer<Body> setup) {
    var coordinates = new Coordinates(galaxy, system, position, CoordinatesKind.MOON);
    return body(userId, coordinates, "Moon", BodyType.MOON, setup);
  }

  private long body(long userId, Coordinates coordinates, String name, BodyType type, Consumer<Body> setup) {
    return inTransaction(() -> {
      var now = now();
      var body = new Body();
      body.setUser(userRepository.getReferenceById(userId));
      body.setCoordinates(coordinates);
      body.setName(name);
      body.setCreatedAt(now);
      body.setUpdatedAt(now);
      body.setDiameter(12800);
      body.setTemperature(40);
      body.setType(type);
      body.setImage(1);
      body.setResources(new Resources());
      body.setProductionFactors(new ProductionFactors());
      body.setLastJumpAt(now);
      body.setBuildings(Collections.emptyMap());
      body.setUnits(Collections.emptyMap());
      body.setBuildingQueue(Collections.emptySortedMap());
      body.setShipyardQueue(Collections.emptyList());
      setup.accept(body);
      var bodyId = bodyRepository.save(body).getId();
      cacheObserver.notifyBodyCreated(userId);
      return bodyId;
    });
  }

  // For requests: .with(fixtures.signedIn(userId))
  public RequestPostProcessor signedIn(long userId) {
    return SecurityMockMvcRequestPostProcessors.user(principal(userId));
  }

  // For service calls. A request through mvc clears it.
  public void actAs(long userId) {
    var principal = principal(userId);
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    SecurityContextHolder.setContext(context);
  }

  private UserDetails principal(long userId) {
    var email = inTransaction(() -> userRepository.findById(userId).orElseThrow().getEmail());
    return userDetailsService.loadUserByUsername(email);
  }
}
