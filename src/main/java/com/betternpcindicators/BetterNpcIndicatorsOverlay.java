package com.betternpcindicators;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.game.NpcUtil;
import net.runelite.client.plugins.npchighlight.NpcIndicatorsConfig;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Clears the projected model of every tracked NPC out of the 2D overlay layer so the NPC
 * renders on top of its own tile / true tile highlight.
 *
 * With the GPU plugin, overlays are drawn onto a transparent layer composited over the 3D scene.
 * The core NPC overlay draws its highlights first; this overlay runs after it and erases the NPC's
 * model triangles, so the scene (and the NPC) shows through where the model is.
 *
 * Erase technique adapted from Improved Tile Indicators by LeikvollE (BSD-2-Clause).
 */
class BetterNpcIndicatorsOverlay extends Overlay
{
	/**
	 * The core NpcOverlay uses Overlay.PRIORITY_DEFAULT (0.25). For dynamic overlays a higher
	 * priority draws later, so anything at or below this priority (NPC Indicators tiles, player
	 * tile indicators, ground markers...) ends up underneath the NPC. Improved Tile Indicators
	 * uses 0.6 for its erase pass too, so the two can run side by side.
	 */
	private static final float ERASE_PRIORITY = 0.6f;

	private final Client client;
	private final NpcUtil npcUtil;
	private final BetterNpcIndicatorsPlugin plugin;
	private final BetterNpcIndicatorsConfig config;

	@Inject
	private BetterNpcIndicatorsOverlay(Client client, NpcUtil npcUtil, BetterNpcIndicatorsPlugin plugin, BetterNpcIndicatorsConfig config)
	{
		this.client = client;
		this.npcUtil = npcUtil;
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
		setPriority(ERASE_PRIORITY);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.drawBelowNpcs() || !plugin.isNpcIndicatorsEnabled())
		{
			return null;
		}

		// Without the GPU plugin the overlay is painted straight onto the scene buffer,
		// so "clearing" would just punch a black hole where the NPC is.
		if (!client.isGpu())
		{
			return null;
		}

		// NpcOverlay draws nothing during cutscenes, so there is nothing to erase.
		if (client.getVarbitValue(VarbitID.CUTSCENE_STATUS) == 1)
		{
			return null;
		}

		final Player local = client.getLocalPlayer();
		if (local == null)
		{
			return null;
		}
		final LocalPoint playerLp = local.getLocalLocation();
		if (playerLp == null)
		{
			return null;
		}

		final NpcIndicatorsConfig npcConfig = plugin.getNpcIndicatorsConfig();
		final boolean tileStylesOnly = config.tileStylesOnly();

		final List<NPC> targets = plugin.getTrackedNpcs().values().stream()
			.filter(t -> !tileStylesOnly || t.isTileStyle())
			.map(BetterNpcIndicatorsPlugin.TrackedNpc::getNpc)
			.filter(npc -> wouldBeDrawn(npc, npcConfig))
			.sorted(Comparator.comparingInt(npc -> npc.getLocalLocation().distanceTo(playerLp)))
			.limit(config.maxNpcs())
			.collect(Collectors.toList());

		for (NPC npc : targets)
		{
			eraseNpc(graphics, npc);
		}

		return null;
	}

	/**
	 * The visibility rules NPC Indicators applies before drawing a highlight. If it would not
	 * have drawn anything there is nothing to erase, and erasing only costs FPS.
	 */
	private boolean wouldBeDrawn(NPC npc, NpcIndicatorsConfig npcConfig)
	{
		if (npc.getLocalLocation() == null)
		{
			return false;
		}

		final NPCComposition composition = npc.getTransformedComposition();
		if (composition == null || !composition.isInteractible())
		{
			return false;
		}

		if (npcConfig != null)
		{
			if (npcConfig.ignoreDeadNpcs() && npcUtil.isDying(npc))
			{
				return false;
			}
			if (npcConfig.ignorePets() && composition.isFollower())
			{
				return false;
			}
		}

		return true;
	}

	private void eraseNpc(final Graphics2D graphics, final NPC npc)
	{
		final WorldView wv = npc.getWorldView();
		if (wv == null)
		{
			return;
		}

		final Model model = npc.getModel();
		if (model == null)
		{
			return;
		}

		final int vCount = model.getVerticesCount();
		if (vCount == 0)
		{
			return;
		}

		final LocalPoint lp = npc.getLocalLocation();
		final int localZ = Perspective.getFootprintTileHeight(client, lp, wv.getPlane(), npc.getFootprintSize())
			- npc.getAnimationHeightOffset();

		final float[] x3d = model.getVerticesX();
		final float[] y3d = model.getVerticesY();
		final float[] z3d = model.getVerticesZ();
		final int[] x2d = new int[vCount];
		final int[] y2d = new int[vCount];

		// RuneLite models store height in Y and modelToCanvas wants the vertical axis last,
		// so Y and Z are swapped here (same as the core ModelOutlineRenderer).
		Perspective.modelToCanvas(client, wv, vCount, lp.getX(), lp.getY(), localZ, npc.getCurrentOrientation(),
			x3d, z3d, y3d, x2d, y2d);

		final int clipX1 = client.getViewportXOffset();
		final int clipY1 = client.getViewportYOffset();
		final int clipX2 = client.getViewportWidth() + clipX1;
		final int clipY2 = client.getViewportHeight() + clipY1;

		boolean anyVisible = false;
		for (int i = 0; i < vCount; i++)
		{
			final int x = x2d[i];
			final int y = y2d[i];
			if (x >= clipX1 && x < clipX2 && y >= clipY1 && y < clipY2)
			{
				anyVisible = true;
				break;
			}
		}
		if (!anyVisible)
		{
			return;
		}

		final int tCount = model.getFaceCount();
		final int[] f1 = model.getFaceIndices1();
		final int[] f2 = model.getFaceIndices2();
		final int[] f3 = model.getFaceIndices3();
		final byte[] transparencies = model.getFaceTransparencies();

		final Object origAA = graphics.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		final Composite origComposite = graphics.getComposite();
		final Color origColor = graphics.getColor();

		// Antialiasing off so the cleared triangles tile together without seams.
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
		graphics.setComposite(AlphaComposite.Clear);
		graphics.setColor(Color.WHITE);

		final int[] xs = new int[3];
		final int[] ys = new int[3];
		for (int i = 0; i < tCount; i++)
		{
			final int a = f1[i];
			final int b = f2[i];
			final int c = f3[i];

			// Cull faces pointing away from the camera; they are hidden behind the model anyway.
			if (triDirection(x2d[a], y2d[a], x2d[b], y2d[b], x2d[c], y2d[c]) >= 0)
			{
				continue;
			}

			// Skip fully transparent faces so highlights still show through them.
			if (transparencies != null && (transparencies[i] & 255) >= 254)
			{
				continue;
			}

			xs[0] = x2d[a];
			xs[1] = x2d[b];
			xs[2] = x2d[c];
			ys[0] = y2d[a];
			ys[1] = y2d[b];
			ys[2] = y2d[c];
			graphics.fillPolygon(xs, ys, 3);
		}

		graphics.setColor(origColor);
		graphics.setComposite(origComposite);
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
			origAA != null ? origAA : RenderingHints.VALUE_ANTIALIAS_DEFAULT);
	}

	private static int triDirection(int x1, int y1, int x2, int y2, int x3, int y3)
	{
		return (x2 - x1) * (y3 - y1) - (y2 - y1) * (x3 - x1);
	}
}
