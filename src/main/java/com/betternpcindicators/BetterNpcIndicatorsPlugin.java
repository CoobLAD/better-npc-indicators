package com.betternpcindicators;

import com.google.inject.Provides;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.NPC;
import net.runelite.api.WorldView;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.NpcChanged;
import net.runelite.api.events.NpcDespawned;
import net.runelite.api.events.NpcSpawned;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.npchighlight.NpcIndicatorsConfig;
import net.runelite.client.plugins.npchighlight.NpcIndicatorsPlugin;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Text;
import net.runelite.client.util.WildcardMatcher;

/**
 * Better NPC Indicators: draws the Tile / True Tile highlights from the built-in NPC Indicators
 * plugin underneath the NPC model, the same way "Draw overlays below NPC" works in
 * Improved Tile Indicators.
 *
 * The plugin keeps its own view of which NPCs NPC Indicators is highlighting by applying the same
 * rules NPC Indicators does: the "NPCs to highlight" list (wildcards included, and Tag-All writes
 * to that list), the global highlight style toggles, and the per-NPC style set via the colour
 * picker's style menu. Plain right-click "Tag" / "Un-tag" is mirrored by watching for those menu
 * clicks and keeping the same per-index tag set NPC Indicators keeps. Everything is read through
 * public RuneLite API, nothing is reflected.
 */
@Slf4j
@PluginDescriptor(
	name = "Better NPC Indicators",
	description = "Draws NPC Indicators tile and true tile highlights underneath the NPC (requires GPU)",
	tags = {"npc", "indicators", "highlight", "tile", "true tile", "below", "underneath", "overlay"}
)
public class BetterNpcIndicatorsPlugin extends Plugin
{
	private static final String STYLE_HULL = "hull";
	private static final String STYLE_TILE = "tile";
	private static final String STYLE_TRUE_TILE = "truetile";
	private static final String STYLE_SW_TILE = "swtile";
	private static final String STYLE_SW_TRUE_TILE = "swtruetile";
	private static final String STYLE_OUTLINE = "outline";

	// Menu options NPC Indicators adds on shift right-click. Tag-All / Un-tag-All change the
	// config list, which we pick up via ConfigChanged, so only the plain Tag pair is mirrored here.
	private static final String TAG = "Tag";
	private static final String UNTAG = "Un-tag";

	@Value
	static class TrackedNpc
	{
		NPC npc;
		/** Highlight uses one of the four tile styles. */
		boolean tileStyle;
		/** Highlight draws anything on the scene at all (tile styles, hull or outline). */
		boolean anyStyle;
	}

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ConfigManager configManager;

	@Inject
	private PluginManager pluginManager;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private BetterNpcIndicatorsOverlay overlay;

	@Inject
	private BetterNpcIndicatorsConfig config;

	private NpcIndicatorsConfig npcIndicatorsConfig;

	private List<String> highlights = Collections.emptyList();

	@Getter(AccessLevel.PACKAGE)
	private final Map<NPC, TrackedNpc> trackedNpcs = new HashMap<>();

	/** NPC indices tagged via the right-click Tag option. Mirrors NpcIndicatorsPlugin.npcTags. */
	private final Set<Integer> npcTags = new HashSet<>();

	/** Whether the built-in NPC Indicators plugin is turned on. If it isn't, nothing is drawn, so nothing to erase. */
	@Getter(AccessLevel.PACKAGE)
	private boolean npcIndicatorsEnabled;

	@Provides
	BetterNpcIndicatorsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(BetterNpcIndicatorsConfig.class);
	}

	@Override
	protected void startUp()
	{
		npcIndicatorsConfig = configManager.getConfig(NpcIndicatorsConfig.class);
		refreshNpcIndicatorsEnabled();
		overlayManager.add(overlay);
		clientThread.invoke(this::rebuild);
	}

	@Override
	protected void shutDown()
	{
		overlayManager.remove(overlay);
		trackedNpcs.clear();
		npcTags.clear();
		highlights = Collections.emptyList();
	}

	NpcIndicatorsConfig getNpcIndicatorsConfig()
	{
		return npcIndicatorsConfig;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGIN_SCREEN ||
			event.getGameState() == GameState.HOPPING)
		{
			trackedNpcs.clear();
			npcTags.clear();
		}
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		if (event.getMenuAction() != MenuAction.RUNELITE)
		{
			return;
		}

		final String option = event.getMenuOption();
		if (!TAG.equals(option) && !UNTAG.equals(option))
		{
			return;
		}

		final MenuEntry entry = event.getMenuEntry();
		final WorldView wv = client.getWorldView(entry.getWorldViewId());
		if (wv == null)
		{
			return;
		}

		final int id = entry.getIdentifier();
		final NPC npc = wv.npcs().byIndex(id);
		if (npc == null || npc.getName() == null)
		{
			return;
		}

		// Same toggle logic as NpcIndicatorsPlugin.tag(): if the NPC is currently highlighted, this
		// click un-tags it; otherwise it tags it. Tags are not remembered inside instances.
		if (trackedNpcs.containsKey(npc))
		{
			npcTags.remove(id);
			if (!highlightMatchesNpcName(npc.getName()))
			{
				trackedNpcs.remove(npc);
			}
		}
		else
		{
			if (!wv.isInstance())
			{
				npcTags.add(id);
			}
			final TrackedNpc tracked = describe(npc);
			if (tracked.isAnyStyle())
			{
				trackedNpcs.put(npc, tracked);
			}
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		// Any change to NPC Indicators (list, styles, Tag-All, per-NPC style) changes what it draws,
		// so rebuild. Our own config only has toggles the overlay reads live, no rebuild needed.
		if (event.getGroup().equals(NpcIndicatorsConfig.GROUP))
		{
			clientThread.invoke(this::rebuild);
		}
	}

	@Subscribe
	public void onPluginChanged(PluginChanged event)
	{
		if (event.getPlugin() instanceof NpcIndicatorsPlugin)
		{
			npcIndicatorsEnabled = event.isLoaded();
		}
	}

	@Subscribe
	public void onNpcSpawned(NpcSpawned event)
	{
		track(event.getNpc());
	}

	@Subscribe
	public void onNpcDespawned(NpcDespawned event)
	{
		trackedNpcs.remove(event.getNpc());
	}

	@Subscribe
	public void onNpcChanged(NpcChanged event)
	{
		// The NPC's id (and so its name and per-NPC style) may have changed.
		trackedNpcs.remove(event.getNpc());
		track(event.getNpc());
	}

	private void refreshNpcIndicatorsEnabled()
	{
		final Collection<Plugin> plugins = pluginManager.getPlugins();
		for (Plugin p : plugins)
		{
			if (p instanceof NpcIndicatorsPlugin)
			{
				npcIndicatorsEnabled = pluginManager.isPluginEnabled(p);
				return;
			}
		}
		npcIndicatorsEnabled = false;
	}

	private void rebuild()
	{
		highlights = getHighlights();
		trackedNpcs.clear();

		if (client.getGameState() != GameState.LOGGED_IN &&
			client.getGameState() != GameState.LOADING)
		{
			return;
		}

		final WorldView top = client.getTopLevelWorldView();
		if (top != null)
		{
			rebuildWorldView(top);
		}
	}

	private void rebuildWorldView(WorldView wv)
	{
		for (NPC npc : wv.npcs())
		{
			track(npc);
		}
		for (WorldView sub : wv.worldViews())
		{
			rebuildWorldView(sub);
		}
	}

	private void track(NPC npc)
	{
		final String npcName = npc.getName();
		if (npcName == null)
		{
			return;
		}

		if (!npcTags.contains(npc.getIndex()) && !highlightMatchesNpcName(npcName))
		{
			return;
		}

		final TrackedNpc tracked = describe(npc);
		if (tracked.isAnyStyle())
		{
			trackedNpcs.put(npc, tracked);
		}
	}

	/** Mirrors NpcIndicatorsPlugin.highlightedNpc(): a per-NPC tag style overrides the global toggles. */
	private TrackedNpc describe(NPC npc)
	{
		final String style = configManager.getConfiguration(NpcIndicatorsConfig.GROUP, "tagstyle_" + npc.getId());
		final boolean hull, tile, trueTile, swTile, swTrueTile, outline;
		if (style != null)
		{
			hull = STYLE_HULL.equals(style);
			tile = STYLE_TILE.equals(style);
			trueTile = STYLE_TRUE_TILE.equals(style);
			swTile = STYLE_SW_TILE.equals(style);
			swTrueTile = STYLE_SW_TRUE_TILE.equals(style);
			outline = STYLE_OUTLINE.equals(style);
		}
		else
		{
			hull = npcIndicatorsConfig.highlightHull();
			tile = npcIndicatorsConfig.highlightTile();
			trueTile = npcIndicatorsConfig.highlightTrueTile();
			swTile = npcIndicatorsConfig.highlightSouthWestTile();
			swTrueTile = npcIndicatorsConfig.highlightSouthWestTrueTile();
			outline = npcIndicatorsConfig.highlightOutline();
		}

		final boolean tileStyle = tile || trueTile || swTile || swTrueTile;
		return new TrackedNpc(npc, tileStyle, tileStyle || hull || outline);
	}

	private List<String> getHighlights()
	{
		final String configNpcs = npcIndicatorsConfig.getNpcToHighlight();
		if (configNpcs == null || configNpcs.isEmpty())
		{
			return Collections.emptyList();
		}
		return Text.fromCSV(configNpcs);
	}

	private boolean highlightMatchesNpcName(String npcName)
	{
		for (String highlight : highlights)
		{
			if (WildcardMatcher.matches(highlight, npcName))
			{
				return true;
			}
		}
		return false;
	}
}
