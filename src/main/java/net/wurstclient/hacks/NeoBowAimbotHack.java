/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import java.awt.Color;
import java.util.Comparator;
import java.util.function.ToDoubleFunction;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.GUIRenderListener;
import net.wurstclient.events.RenderListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.settings.ColorSetting;
import net.wurstclient.settings.EnumSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.settings.SliderSetting.ValueDisplay;
import net.wurstclient.settings.filterlists.EntityFilterList;
import net.wurstclient.util.EntityUtils;
import net.wurstclient.util.RenderUtils;
import net.wurstclient.util.RotationUtils;

@SearchTags({"neo bow aimbot", "advanced bow aimbot"})
public final class NeoBowAimbotHack extends Hack
	implements UpdateListener, RenderListener, GUIRenderListener
{
	private final EnumSetting<Priority> priority =
		new EnumSetting<>("優先級 (Priority)",
			"決定優先攻擊哪個實體。\n" + "\u00a7l距離\u00a7r - 攻擊最近的實體。\n"
				+ "\u00a7l角度\u00a7r - 攻擊需要最少頭部轉動的實體。\n"
				+ "\u00a7l角度+距離\u00a7r - 角度與距離的綜合，通常最能猜中你想打的目標。\n"
				+ "\u00a7l血量\u00a7r - 攻擊最弱的實體。",
			Priority.values(), Priority.ANGLE_DIST);
	
	private final SliderSetting predictMovement = new SliderSetting(
		"移動預判強度 (Prediction)", "控制動態移動預判演算法的強度。這會基於伺服器 tick 速度推算目標未來位置。", 1.0,
		0, 2, 0.05, ValueDisplay.PERCENTAGE);
	
	private final SliderSetting customVelocityMulti =
		new SliderSetting("初速度倍率 (Velocity Multi)",
			"如果您所在的伺服器擁有自訂的『彈射物速度』屬性，或是您開啟了 ArrowDmgHack，您可以調高此數值來修正拋物線計算。",
			1.0, 0.1, 10.0, 0.1, ValueDisplay.DECIMAL);
	
	private final CheckboxSetting silentAim = new CheckboxSetting(
		"靜默鎖定 (Silent Aim)", "俗稱魔法子彈。在發射時只轉動伺服器端的視角，您的客戶端畫面不會跟著轉動。", true);
	
	private final EntityFilterList entityFilters =
		EntityFilterList.genericCombat();
	
	private final ColorSetting color =
		new ColorSetting("ESP 顏色", "框住鎖定目標的方框顏色。", Color.MAGENTA);
	
	private Entity target;
	private float velocity;
	
	public NeoBowAimbotHack()
	{
		super("NeoBowAimbot");
		
		setCategory(Category.COMBAT);
		addSetting(priority);
		addSetting(predictMovement);
		addSetting(customVelocityMulti);
		addSetting(silentAim);
		
		entityFilters.forEach(this::addSetting);
		
		addSetting(color);
	}
	
	@Override
	protected void onEnable()
	{
		// disable conflicting hacks
		WURST.getHax().excavatorHack.setEnabled(false);
		WURST.getHax().templateToolHack.setEnabled(false);
		WURST.getHax().bowAimbotHack.setEnabled(false);
		
		// register event listeners
		EVENTS.add(GUIRenderListener.class, this);
		EVENTS.add(RenderListener.class, this);
		EVENTS.add(UpdateListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(GUIRenderListener.class, this);
		EVENTS.remove(RenderListener.class, this);
		EVENTS.remove(UpdateListener.class, this);
	}
	
	@Override
	public void onUpdate()
	{
		ClientPlayerEntity player = MC.player;
		
		// check if item is ranged weapon
		ItemStack stack = MC.player.getInventory().getMainHandStack();
		Item item = stack.getItem();
		if(!(item instanceof BowItem || item instanceof CrossbowItem))
		{
			target = null;
			return;
		}
		
		// check if using bow
		if(item instanceof BowItem && !MC.options.useKey.isPressed()
			&& !player.isUsingItem())
		{
			target = null;
			return;
		}
		
		// check if crossbow is loaded
		if(item instanceof CrossbowItem && !CrossbowItem.isCharged(stack))
		{
			target = null;
			return;
		}
		
		// set target
		if(filterEntities(Stream.of(target)) == null)
			target = filterEntities(StreamSupport
				.stream(MC.world.getEntities().spliterator(), true));
		
		if(target == null)
			return;
		
		// calculate base velocity fraction (0.0 to 1.0) based on charge
		float chargeFraction = (72000 - player.getItemUseTimeLeft()) / 20F;
		chargeFraction =
			(chargeFraction * chargeFraction + chargeFraction * 2) / 3;
		if(chargeFraction > 1)
			chargeFraction = 1;
		
		// For rendering purposes, use chargeFraction directly
		velocity = chargeFraction;
		
		// Calculate the actual real-world velocity (blocks per tick)
		// Bow base max velocity is ~3.0. Crossbow is ~3.15.
		float baseProjVelocity = (item instanceof CrossbowItem) ? 3.15f : 3.0f;
		float actualVelocity = baseProjVelocity * chargeFraction
			* (float)customVelocityMulti.getValue();
		
		if(actualVelocity <= 0.1f)
			return; // Not drawn enough to shoot properly
			
		// Calculate Server-Side Silent Aim Prediction (20 TPS)
		if(silentAim.isChecked())
		{
			Vec3d playerPos = RotationUtils.getEyesPos();
			Vec3d targetCenter = target.getBoundingBox().getCenter();
			Vec3d predictedPos = getPredictedPos(target, targetCenter,
				actualVelocity, playerPos);
			
			float[] rotations =
				calculateRotations(playerPos, predictedPos, actualVelocity);
			WURST.getRotationFaker().faceCustom(rotations[0], rotations[1]);
		}
	}
	
	private Vec3d getPredictedPos(Entity target, Vec3d targetPos,
		float actualVelocity, Vec3d playerPos)
	{
		Vec3d targetVelocity = new Vec3d(target.getX() - target.prevX,
			target.getY() - target.prevY, target.getZ() - target.prevZ);
		
		double distance = playerPos.distanceTo(targetPos);
		double timeOfFlight = distance / actualVelocity;
		double pred = predictMovement.getValue();
		
		return new Vec3d(targetPos.x + (targetVelocity.x * timeOfFlight * pred),
			targetPos.y, // Aim center mass, ignore Y velocity for stability
			targetPos.z + (targetVelocity.z * timeOfFlight * pred));
	}
	
	private float[] calculateRotations(Vec3d playerPos, Vec3d targetPos,
		float actualVelocity)
	{
		double deltaX = targetPos.x - playerPos.x;
		double deltaZ = targetPos.z - playerPos.z;
		double deltaY = targetPos.y - playerPos.y;
		
		float neededYaw =
			(float)Math.toDegrees(Math.atan2(deltaZ, deltaX)) - 90;
		
		double hDistance = Math.sqrt(deltaX * deltaX + deltaZ * deltaZ);
		double hDistanceSq = hDistance * hDistance;
		float g = 0.05F;
		float vSq = actualVelocity * actualVelocity;
		float vPow4 = vSq * vSq;
		double root = vPow4 - g * (g * hDistanceSq + 2 * deltaY * vSq);
		
		float neededPitch;
		if(root < 0 || Float.isNaN((float)root))
		{
			neededPitch = (float)-Math.toDegrees(Math.atan2(deltaY, hDistance));
		}else
		{
			neededPitch = (float)-Math.toDegrees(
				Math.atan((vSq - Math.sqrt(root)) / (g * hDistance)));
		}
		
		return new float[]{neededYaw, neededPitch};
	}
	
	private Entity filterEntities(Stream<Entity> s)
	{
		Stream<Entity> stream = s.filter(EntityUtils.IS_ATTACKABLE);
		stream = entityFilters.applyTo(stream);
		
		return stream.min(priority.getSelected().comparator).orElse(null);
	}
	
	@Override
	public void onRender(MatrixStack matrixStack, float partialTicks)
	{
		if(target == null)
			return;
		
		// --- Butter Smooth Client-Side Aiming (144+ FPS) ---
		if(!silentAim.isChecked() && velocity >= 0.01f)
		{
			float baseProjVelocity =
				(MC.player.getMainHandStack().getItem() instanceof CrossbowItem)
					? 3.15f : 3.0f;
			float actualVelocity = baseProjVelocity * velocity
				* (float)customVelocityMulti.getValue();
			
			if(actualVelocity > 0.1f)
			{
				ClientPlayerEntity player = MC.player;
				// Interpolate player eye pos
				double eyeHeight = player.getEyeHeight(player.getPose());
				Vec3d playerPos = new Vec3d(
					MathHelper.lerp(partialTicks, player.prevX, player.getX()),
					MathHelper.lerp(partialTicks, player.prevY, player.getY())
						+ eyeHeight,
					MathHelper.lerp(partialTicks, player.prevZ, player.getZ()));
				
				// Interpolate target pos
				Box box = EntityUtils.getLerpedBox(target, partialTicks);
				Vec3d targetCenter = box.getCenter();
				
				Vec3d predictedPos = getPredictedPos(target, targetCenter,
					actualVelocity, playerPos);
				float[] rotations =
					calculateRotations(playerPos, predictedPos, actualVelocity);
				
				player.setYaw(RotationUtils.limitAngleChange(player.getYaw(),
					rotations[0]));
				player.setPitch(rotations[1]);
			}
		}
		
		Box box = EntityUtils.getLerpedBox(target, partialTicks)
			.offset(0, 0.05, 0).expand(0.05);
		
		int quadColor = color.getColorI(0.5F * velocity);
		RenderUtils.drawSolidBox(matrixStack, box, quadColor, false);
		
		int lineColor = color.getColorI(0.25F * velocity);
		RenderUtils.drawOutlinedBox(matrixStack, box, lineColor, false);
	}
	
	@Override
	public void onRenderGUI(DrawContext context, float partialTicks)
	{
		if(target == null)
			return;
		
		String message;
		if(velocity < 1)
			message = "蓄力中 (Charging): " + (int)(velocity * 100) + "%";
		else
			message = "已鎖定 (Target Locked)";
		
		TextRenderer tr = MC.textRenderer;
		int msgWidth = tr.getWidth(message);
		
		int msgX1 = context.getScaledWindowWidth() / 2 - msgWidth / 2;
		int msgX2 = msgX1 + msgWidth + 3;
		int msgY1 = context.getScaledWindowHeight() / 2 + 1;
		int msgY2 = msgY1 + 10;
		
		// background
		context.fill(msgX1, msgY1, msgX2, msgY2, 0x80000000);
		
		// text
		context.drawText(tr, message, msgX1 + 2, msgY1 + 1, 0xFFFFFFFF, false);
	}
	
	public Entity getTarget()
	{
		return target;
	}
	
	public EnumSetting<Priority> getPriority()
	{
		return priority;
	}
	
	public SliderSetting getPredictMovement()
	{
		return predictMovement;
	}
	
	public SliderSetting getCustomVelocityMulti()
	{
		return customVelocityMulti;
	}
	
	public CheckboxSetting getSilentAim()
	{
		return silentAim;
	}
	
	private enum Priority
	{
		DISTANCE("距離 (Distance)", e -> MC.player.squaredDistanceTo(e)),
		
		ANGLE("角度 (Angle)",
			e -> RotationUtils
				.getAngleToLookVec(e.getBoundingBox().getCenter())),
		
		ANGLE_DIST("角度+距離 (Angle+Dist)",
			e -> Math
				.pow(RotationUtils
					.getAngleToLookVec(e.getBoundingBox().getCenter()), 2)
				+ MC.player.squaredDistanceTo(e)),
		
		HEALTH("血量 (Health)", e -> e instanceof LivingEntity
			? ((LivingEntity)e).getHealth() : Integer.MAX_VALUE);
		
		private final String name;
		private final Comparator<Entity> comparator;
		
		private Priority(String name, ToDoubleFunction<Entity> keyExtractor)
		{
			this.name = name;
			comparator = Comparator.comparingDouble(keyExtractor);
		}
		
		@Override
		public String toString()
		{
			return name;
		}
	}
}
