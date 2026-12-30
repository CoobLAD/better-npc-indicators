package com.betternpcindicators;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

@ConfigGroup(BetterNpcIndicatorsConfig.GROUP)
public interface BetterNpcIndicatorsConfig extends Config
{
	String GROUP = "betternpcindicators";

	@ConfigSection(
		name = "Draw below NPCs",
		description = "Draw NPC Indicators tile highlights underneath the NPC model",
		position = 0
	)
	String belowSection = "belowSection";

	@ConfigItem(
		keyName = "drawBelowNpcs",
		name = "Draw highlights below NPCs",
		description = "Requires GPU. Draws NPC Indicators tile / true tile highlights underneath the NPC instead of over the top of it.",
		section = belowSection,
		position = 1
	)
	default boolean drawBelowNpcs()
	{
		return true;
	}

	@ConfigItem(
		keyName = "tileStylesOnly",
		name = "Tile styles only",
		description = "Only draw below NPCs whose NPC Indicators highlight style is Tile, True Tile, South West Tile or South West True Tile. " +
			"Turn off to also draw below NPCs highlighted with Hull or Outline.",
		section = belowSection,
		position = 2
	)
	default boolean tileStylesOnly()
	{
		return true;
	}

	@ConfigItem(
		keyName = "maxNpcs",
		name = "NPC limit",
		description = "Maximum number of highlighted NPCs (closest to you first) processed each frame. " +
			"Each NPC costs some FPS, so keep this low in crowded areas. Best used for bosses.",
		section = belowSection,
		position = 3
	)
	@Range(
		min = 1,
		max = 30
	)
	default int maxNpcs()
	{
		return 10;
	}
}
