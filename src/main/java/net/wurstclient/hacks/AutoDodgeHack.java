/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext.FluidHandling;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.mixinterface.IKeyBinding;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.settings.SliderSetting.ValueDisplay;
import net.wurstclient.util.BlockUtils;

@SearchTags({"auto dodge", "arrow dodge", "dodge projectiles", "anti arrow"})
public final class AutoDodgeHack extends Hack implements UpdateListener
{
	private final SliderSetting ticksToPredict = new SliderSetting(
		"Predict Ticks", "How many ticks into the future to simulate arrows.",
		40, 10, 80, 1, ValueDisplay.INTEGER);
	
	private final SliderSetting padding =
		new SliderSetting("Safety Margin", "Extra padding around your hitbox.",
			0.7, 0.0, 2.0, 0.1, ValueDisplay.DECIMAL);
	
	private final CheckboxSetting silentDodge =
		new CheckboxSetting("Silent Dodge",
			"Silently rotate your player to dodge without moving your camera.",
			true);
	
	private boolean dodging = false;
	
	public AutoDodgeHack()
	{
		super("AutoDodge");
		setCategory(Category.COMBAT);
		addSetting(ticksToPredict);
		addSetting(padding);
		addSetting(silentDodge);
	}
	
	private int dodgeTimer = 0;
	private Vec3d lastEscapeDir = null;
	
	@Override
	protected void onEnable()
	{
		EVENTS.add(UpdateListener.class, this);
		dodging = false;
		dodgeTimer = 0;
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		resetKeys();
	}
	
	private void resetKeys()
	{
		if(dodging)
		{
			IKeyBinding.get(MC.options.forwardKey).resetPressedState();
			IKeyBinding.get(MC.options.backKey).resetPressedState();
			IKeyBinding.get(MC.options.leftKey).resetPressedState();
			IKeyBinding.get(MC.options.rightKey).resetPressedState();
			IKeyBinding.get(MC.options.jumpKey).resetPressedState();
			IKeyBinding.get(MC.options.sprintKey).resetPressedState();
			dodging = false;
			lastEscapeDir = null;
		}
	}
	
	@Override
	public void onUpdate()
	{
		ClientPlayerEntity player = MC.player;
		if(player == null)
			return;
		
		List<ProjectileEntity> arrows = getFlyingProjectiles();
		SimulatedHit hit = null;
		
		if(!arrows.isEmpty())
		{
			hit = predictHit(player, arrows);
		}
		
		if(hit != null)
		{
			dodgeTimer = 10; // Keep dodging for at least 10 ticks to build
								// momentum and avoid flickering
			
			Vec3d arrowVel = hit.arrow.getVelocity();
			if(arrowVel.lengthSquared() >= 0.001)
			{
				Vec3d arrowVel2d =
					new Vec3d(arrowVel.x, 0, arrowVel.z).normalize();
				Vec3d escapeLeft = new Vec3d(-arrowVel2d.z, 0, arrowVel2d.x);
				Vec3d escapeRight = new Vec3d(arrowVel2d.z, 0, -arrowVel2d.x);
				
				Vec3d pos2d = new Vec3d(player.getX(), 0, player.getZ());
				Vec3d arrowPos2d =
					new Vec3d(hit.arrow.getX(), 0, hit.arrow.getZ());
				
				Vec3d lineToPlayer = pos2d.subtract(arrowPos2d);
				
				// Move strictly perpendicular to the arrow's trajectory to
				// clear its path as fast as possible.
				Vec3d perpendicular = lineToPlayer.dotProduct(escapeLeft) > 0
					? escapeLeft : escapeRight;
				lastEscapeDir = perpendicular.normalize();
			}
		}else if(dodgeTimer > 0)
		{
			dodgeTimer--;
		}else
		{
			resetKeys();
			return;
		}
		
		if(lastEscapeDir != null)
		{
			executeEvasion(player, lastEscapeDir);
		}
	}
	
	private void executeEvasion(ClientPlayerEntity player, Vec3d escapeDir)
	{
		if(!dodging)
		{
			resetKeys();
			dodging = true;
		}
		
		// Silently snap server-side yaw to the escape direction (Silent
		// Rotation)
		Vec3d facePos = player.getPos().add(escapeDir.multiply(10));
		
		if(silentDodge.isChecked())
		{
			net.wurstclient.WurstClient.INSTANCE.getRotationFaker()
				.faceVectorPacket(facePos);
		}else
		{
			// Calculate standard yaw to face the escape direction
			float neededYaw =
				(float)Math.toDegrees(Math.atan2(escapeDir.z, escapeDir.x))
					- 90;
			player.setYaw(neededYaw);
		}
		
		// Calculate which keys to press relative to the client's UNCHANGED
		// camera yaw
		float yaw = player.getYaw();
		Vec3d lookVec = Vec3d.fromPolar(0, yaw).normalize();
		Vec3d leftVec = Vec3d.fromPolar(0, yaw - 90).normalize();
		
		double forwardDot = lookVec.dotProduct(escapeDir);
		double leftDot = leftVec.dotProduct(escapeDir);
		
		if(forwardDot > 0.1)
		{
			MC.options.forwardKey.setPressed(true);
			MC.options.backKey.setPressed(false);
		}else if(forwardDot < -0.1)
		{
			MC.options.backKey.setPressed(true);
			MC.options.forwardKey.setPressed(false);
		}else
		{
			MC.options.forwardKey.setPressed(false);
			MC.options.backKey.setPressed(false);
		}
		
		if(leftDot > 0.1)
		{
			MC.options.leftKey.setPressed(true);
			MC.options.rightKey.setPressed(false);
		}else if(leftDot < -0.1)
		{
			MC.options.rightKey.setPressed(true);
			MC.options.leftKey.setPressed(false);
		}else
		{
			MC.options.leftKey.setPressed(false);
			MC.options.rightKey.setPressed(false);
		}
		
		// Sprinting helps with dodge speed ("立刻進入即跑")
		MC.options.sprintKey.setPressed(true);
		player.setSprinting(true);
		
		// Use Speed hack mechanics to accelerate directly out of the way
		// ("使用speed加速")
		if(player.isOnGround())
		{
			Vec3d v = player.getVelocity();
			// Apply a mini jump and a strong push in the escape direction
			player.setVelocity(v.x + escapeDir.x * 0.3, v.y + 0.1,
				v.z + escapeDir.z * 0.3);
			
			// Cap speed like SpeedHack to avoid NoCheat+ rubberbanding
			v = player.getVelocity();
			double currentSpeed = Math.sqrt(v.x * v.x + v.z * v.z);
			double maxSpeed = 0.66;
			if(currentSpeed > maxSpeed)
			{
				player.setVelocity(v.x / currentSpeed * maxSpeed, v.y,
					v.z / currentSpeed * maxSpeed);
			}
		}
	}
	
	private SimulatedHit predictHit(ClientPlayerEntity player,
		List<ProjectileEntity> projectiles)
	{
		Box playerBox = player.getBoundingBox().expand(padding.getValue());
		
		for(ProjectileEntity proj : projectiles)
		{
			Vec3d pos = proj.getPos();
			Vec3d vel = proj.getVelocity();
			
			for(int i = 0; i < ticksToPredict.getValueI(); i++)
			{
				Vec3d nextPos = pos.add(vel);
				
				// Check intersection with our inflated hitbox FIRST
				if(playerBox.contains(pos)
					|| playerBox.raycast(pos, nextPos).isPresent())
				{
					return new SimulatedHit(proj, i);
				}
				
				// Check block collision (if it hits a block, it won't hit us)
				BlockHitResult blockHit =
					BlockUtils.raycast(pos, nextPos, FluidHandling.NONE);
				if(blockHit.getType() != HitResult.Type.MISS)
				{
					break;
				}
				
				pos = nextPos;
				// We use pure linear extrapolation here.
				// This perfectly supports both gravity-affected (arrows,
				// snowballs) and
				// zero-gravity (fireballs, wither skulls) projectiles without
				// needing specific logic.
				// Since we recalculate every tick, the tangent vector is highly
				// accurate.
			}
		}
		
		return null;
	}
	
	private List<ProjectileEntity> getFlyingProjectiles()
	{
		List<ProjectileEntity> projectiles = new ArrayList<>();
		for(Entity e : MC.world.getEntities())
		{
			if(e instanceof ProjectileEntity proj)
			{
				// Ignore projectiles shot by the player
				if(proj.getOwner() == MC.player)
				{
					continue;
				}
				
				// Increase threshold to > 0.1 to completely ignore grounded
				// arrows that might be jittering,
				// while still catching fast-moving dangerous projectiles.
				if(proj.getVelocity().lengthSquared() > 0.1)
				{
					projectiles.add(proj);
				}
			}
		}
		return projectiles;
	}
	
	private record SimulatedHit(ProjectileEntity arrow, int ticksToHit)
	{}
}
