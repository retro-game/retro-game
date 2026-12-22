package com.github.retro_game.retro_game.unit;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

// A new message goes into all four files.
class MessagesUnitTest {
  private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+");

  @ParameterizedTest
  @ValueSource(strings = {"fr", "pl", "sp"})
  void translation_hasEveryMessage(String language) throws IOException {
    var english = load("/messages.properties");
    var translation = load("/messages_" + language + ".properties");

    assertThat(new TreeSet<>(translation.stringPropertyNames()))
        .containsExactlyElementsOf(new TreeSet<>(english.stringPropertyNames()));
    for (var key : english.stringPropertyNames()) {
      assertThat(placeholders(translation.getProperty(key))).as(key)
          .isEqualTo(placeholders(english.getProperty(key)));
    }
  }

  private static Properties load(String path) throws IOException {
    try (var reader = new InputStreamReader(MessagesUnitTest.class.getResourceAsStream(path), StandardCharsets.UTF_8)) {
      var properties = new Properties();
      properties.load(reader);
      return properties;
    }
  }

  private static Set<String> placeholders(String message) {
    return PLACEHOLDER.matcher(message).results().map(MatchResult::group).collect(Collectors.toSet());
  }
}
