/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.PreMotionListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.settings.EnumSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.settings.SliderSetting.ValueDisplay;

import net.wurstclient.events.PostMotionListener;

@SearchTags({"neodrep", "spin", "derp"})
public final class NeoDrepHack extends Hack
	implements UpdateListener, PreMotionListener, PostMotionListener
{
	private final SliderSetting speed = new SliderSetting("Speed",
		"How fast to spin.", 20, 1, 100, 1, ValueDisplay.DECIMAL);
	
	public enum Direction
	{
		LEFT,
		RIGHT;
	}
	
	private final EnumSetting<Direction> direction = new EnumSetting<>(
		"Direction", "Spin direction.", Direction.values(), Direction.RIGHT);
	
	private float fakeYaw;
	private float prevFakeYaw;
	private float realYaw;
	private int pauseTimer = 0;
	
	public NeoDrepHack()
	{
		super("NeoDrep");
		setCategory(Category.FUN);
		addSetting(speed);
		addSetting(direction);
	}
	
	@Override
	protected void onEnable()
	{
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(PreMotionListener.class, this);
		EVENTS.add(PostMotionListener.class, this);
		if(MC.player != null)
		{
			fakeYaw = MC.player.getYaw();
			prevFakeYaw = fakeYaw;
		}
		pauseTimer = 0;
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(PreMotionListener.class, this);
		EVENTS.remove(PostMotionListener.class, this);
	}
	
	@Override
	public void onUpdate()
	{
		boolean isAimbotEnabled = WURST.getHax().neoBowKillHack.isEnabled()
			|| WURST.getHax().neoBowAimbotHack.isEnabled()
			|| WURST.getHax().bowAimbotHack.isEnabled();
			
		if(isAimbotEnabled && MC.player != null) {
			net.minecraft.item.ItemStack stack = MC.player.getMainHandStack();
			net.minecraft.item.Item item = stack.getItem();
			boolean isBow = item instanceof net.minecraft.item.BowItem || item instanceof net.minecraft.item.CrossbowItem;
			
			float charge = 0;
			if(isBow) {
				if (item instanceof net.minecraft.item.CrossbowItem && net.minecraft.item.CrossbowItem.isCharged(stack)) {
					charge = 1.0f;
				} else if (MC.player.isUsingItem()) {
					charge = (72000 - MC.player.getItemUseTimeLeft()) / 20.0f;
					if (item instanceof net.minecraft.item.BowItem) {
						charge = (charge * charge + charge * 2) / 3.0f;
					}
					if(charge > 1.0f) charge = 1.0f;
				}
			}
			
			if (charge >= 0.95f) {
				pauseTimer = 6; // 0.3s pause after it drops below 95% (after shooting)
			} else if (pauseTimer > 0) {
				pauseTimer--;
			}
		} else {
			pauseTimer = 0;
		}

		if (pauseTimer > 0) {
			// Sync fakeYaw to real yaw so it doesn't snap when resuming
			fakeYaw = MC.player.getYaw();
			prevFakeYaw = fakeYaw;
			return; 
		}

		prevFakeYaw = fakeYaw;
		
		float speedVal = speed.getValueF();
		
		// Apply GCD (Greatest Common Divisor) fix based on mouse sensitivity
		// This prevents modern anti-cheats from dropping rotation packets
		double sensitivity = MC.options.getMouseSensitivity().getValue();
		float f = (float)sensitivity * 0.6F + 0.2F;
		float gcd = f * f * f * 1.2F;
		speedVal -= speedVal % gcd;
		
		if(direction.getSelected() == Direction.LEFT)
		{
			fakeYaw -= speedVal;
		}else
		{
			fakeYaw += speedVal;
		}
		
		// Fix: Wrap degrees to prevent 32-bit float precision loss which causes
		// packet stuttering at high angles
		fakeYaw = net.minecraft.util.math.MathHelper.wrapDegrees(fakeYaw);
	}
	
	@Override
	public void onPreMotion()
	{
		if (pauseTimer > 0) return;

		realYaw = MC.player.getYaw();
		MC.player.setYaw(fakeYaw);
		
		// Properly update current and previous visual yaw for buttery smooth F5
		// rendering
		MC.player.headYaw = fakeYaw;
		MC.player.bodyYaw = fakeYaw;
		MC.player.prevHeadYaw = prevFakeYaw;
		MC.player.prevBodyYaw = prevFakeYaw;
	}
	
	@Override
	public void onPostMotion()
	{
		if (pauseTimer > 0) return;
		MC.player.setYaw(realYaw);
	}
}
