package com.github.retro_game.retro_game.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// Runs the @Scheduled jobs from the cron package.
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
