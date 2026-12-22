package com.github.retro_game.retro_game.unit;

import com.github.retro_game.retro_game.entity.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

// The database stores these enums as ordinals, so their order is fixed. A new value goes to the end.
class PersistedEnumsUnitTest {
  static Stream<Arguments> enums() {
    return Stream.of(
        // The bits of the privileges.
        arguments(AlliancePrivilege.class, List.of("SHOW_APPLICATIONS", "PROCESS_APPLICATIONS", "SHOW_MEMBER_LIST",
            "KICK_USER", "SEE_ONLINE_STATUS", "WRITE_CIRCULAR_MESSAGE", "DISBAND_ALLIANCE", "MANAGE_ALLIANCE",
            "RIGHT_HAND")),
        arguments(BattleResult.class, List.of("ATTACKERS_WIN", "DEFENDERS_WIN", "DRAW")),
        arguments(BodiesSortOrder.class, List.of("EMERGENCE", "COORDINATES", "NAME")),
        arguments(BodyType.class, List.of("MOON", "DRY", "DESERT", "JUNGLE", "NORMAL", "WATER", "ICE", "GAS")),
        arguments(BuildingKind.class, List.of("METAL_MINE", "CRYSTAL_MINE", "DEUTERIUM_SYNTHESIZER", "SOLAR_PLANT",
            "FUSION_REACTOR", "ROBOTICS_FACTORY", "NANITE_FACTORY", "SHIPYARD", "METAL_STORAGE", "CRYSTAL_STORAGE",
            "DEUTERIUM_TANK", "RESEARCH_LAB", "TERRAFORMER", "ALLIANCE_DEPOT", "LUNAR_BASE", "SENSOR_PHALANX",
            "JUMP_GATE", "MISSILE_SILO")),
        arguments(BuildingQueueAction.class, List.of("CONSTRUCT", "DESTROY")),
        arguments(CombatResult.class, List.of("WIN", "DRAW", "LOSS")),
        arguments(CoordinatesKind.class, List.of("PLANET", "MOON", "DEBRIS_FIELD")),
        arguments(EventKind.class, List.of("BUILDING_QUEUE", "SHIPYARD_QUEUE", "TECHNOLOGY_QUEUE", "FLIGHT")),
        arguments(Mission.class, List.of("ATTACK", "COLONIZATION", "DEPLOYMENT", "DESTROY", "ESPIONAGE", "HARVEST",
            "HOLD", "TRANSPORT", "MISSILE_ATTACK")),
        arguments(OtherReportKind.class, List.of("COLONIZATION", "DEPLOYMENT", "HOSTILE_ESPIONAGE", "RETURN",
            "MISSILE_ATTACK")),
        arguments(Sort.Direction.class, List.of("ASC", "DESC")),
        arguments(TechnologyKind.class, List.of("ESPIONAGE_TECHNOLOGY", "COMPUTER_TECHNOLOGY", "WEAPONS_TECHNOLOGY",
            "SHIELDING_TECHNOLOGY", "ARMOR_TECHNOLOGY", "ENERGY_TECHNOLOGY", "HYPERSPACE_TECHNOLOGY",
            "COMBUSTION_DRIVE", "IMPULSE_DRIVE", "HYPERSPACE_DRIVE", "LASER_TECHNOLOGY", "ION_TECHNOLOGY",
            "PLASMA_TECHNOLOGY", "INTERGALACTIC_RESEARCH_NETWORK", "ASTROPHYSICS", "GRAVITON_TECHNOLOGY")),
        arguments(TransportKind.class, List.of("INCOMING", "OUTGOING", "OWN")),
        arguments(UnitKind.class, List.of("SMALL_CARGO", "LARGE_CARGO", "LITTLE_FIGHTER", "HEAVY_FIGHTER", "CRUISER",
            "BATTLESHIP", "COLONY_SHIP", "RECYCLER", "ESPIONAGE_PROBE", "BOMBER", "SOLAR_SATELLITE", "DESTROYER",
            "DEATH_STAR", "ROCKET_LAUNCHER", "LIGHT_LASER", "HEAVY_LASER", "GAIUS_CANNON", "ION_CANNON",
            "PLASMA_TURRET", "SMALL_SHIELD_DOME", "LARGE_SHIELD_DOME", "ANTI_BALLISTIC_MISSILE",
            "INTERPLANETARY_MISSILE")));
  }

  @ParameterizedTest
  @MethodSource("enums")
  void order_isFixed(Class<? extends Enum<?>> type, List<String> names) {
    assertThat(type.getEnumConstants()).extracting(Enum::name).containsExactlyElementsOf(names);
  }
}
