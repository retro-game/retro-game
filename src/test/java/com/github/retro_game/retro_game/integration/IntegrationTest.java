package com.github.retro_game.retro_game.integration;

import com.github.retro_game.retro_game.Application;
import com.github.retro_game.retro_game.service.impl.EventRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

// All integration tests share one application context. So a subclass doesn't configure it, and extends this class
// directly: a class in between counts as another configuration.
@SpringBootTest(
    classes = {Application.class, EventRunner.class, Fixtures.class, Flights.class},
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "spring.datasource.url=jdbc:tc:postgresql:18-trixie:///databasename?TC_INITSCRIPT=file:sql/schema.sql",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver"
    })
@ActiveProfiles("test")
@TestPropertySource("classpath:integration-test.properties")
@AutoConfigureMockMvc
@Tag("integration")
public abstract class IntegrationTest {
  static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:8.2-bookworm"))
      .withExposedPorts(6379);
  private static ApplicationContext sharedContext;

  @Autowired
  protected MockMvcTester mvc;
  @Autowired
  protected Fixtures fixtures;
  @Autowired
  protected EventRunner events;
  @Autowired
  protected Flights flights;
  @Autowired
  private ApplicationContext applicationContext;

  @DynamicPropertySource
  static void redisProperties(DynamicPropertyRegistry registry) {
    redis.start();
    registry.add("spring.data.redis.host", redis::getHost);
    registry.add("spring.data.redis.port", redis::getFirstMappedPort);
  }

  @BeforeEach
  public void startFromEmptyTables() {
    if (sharedContext == null) {
      sharedContext = applicationContext;
    }
    assertThat(applicationContext).as("A second application on the same database").isSameAs(sharedContext);
    fixtures.wipe();
  }
}
