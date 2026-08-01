package net.wurstclient.hacks;

import java.awt.Color;
import java.util.Comparator;
import java.util.function.ToDoubleFunction;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket.Mode;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.client.util.math.MatrixStack;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.GUIRenderListener;
import net.wurstclient.events.RenderListener;
import net.wurstclient.events.StopUsingItemListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.settings.ColorSetting;
import net.wurstclient.settings.EnumSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.settings.SliderSetting.ValueDisplay;
import net.wurstclient.settings.TextFieldSetting;
import net.wurstclient.settings.filterlists.EntityFilterList;
import net.wurstclient.util.EntityUtils;
import net.wurstclient.util.RenderUtils;
import net.wurstclient.util.RotationUtils;

@SearchTags({"neo bow kill", "god bow", "insta kill bow"})
public final class NeoBowKillHack extends Hack
	implements UpdateListener, RenderListener, GUIRenderListener, StopUsingItemListener
{
	public enum AimMode
	{
		AUTO("自動 (Auto)", "基於真實物理速度計算"),
		DELAY("延遲計算 (Delay)", "基於封包數推算延遲 (舊版)"),
		PRECISE("精確微調 (Precise)", "與 NeoBowAimbot 相同的預判演算法");

		private final String name;
		private final String description;

		private AimMode(String name, String description)
		{
			this.name = name;
			this.description = description;
		}

		@Override
		public String toString()
		{
			return name;
		}
	}

	private final EnumSetting<Priority> priority =
		new EnumSetting<>("優先級 (Priority)",
			"決定優先攻擊哪個實體。\n" + "\u00a7l距離\u00a7r - 攻擊最近的實體。\n"
				+ "\u00a7l角度\u00a7r - 攻擊需要最少頭部轉動的實體。\n"
				+ "\u00a7l角度+距離\u00a7r - 角度與距離的綜合，通常最能猜中你想打的目標。\n"
				+ "\u00a7l血量\u00a7r - 攻擊最弱的實體。",
			Priority.values(), Priority.ANGLE_DIST);
	
	private final EnumSetting<AimMode> aimMode = new EnumSetting<>("預判模式 (Aim Mode)",
		"選擇預判演算法。\n"
			+ "\u00a7l自動\u00a7r - 基於真實物理速度計算。\n"
			+ "\u00a7l延遲計算\u00a7r - 舊版基於封包數的延遲計算。\n"
			+ "\u00a7l精確微調\u00a7r - 與 NeoBowAimbot 相同的預判方式。",
		AimMode.values(), AimMode.AUTO);
	
	private final TextFieldSetting packets = new TextFieldSetting(
		"封包數量 (Packets)", "發送的封包數。預設 7000。發送越多傷害越高，但延遲越久。", "7000",
		s -> {
			try {
				int val = Integer.parseInt(s);
				return val > 0;
			} catch(Exception e) {
				return false;
			}
		});
		
	private final SliderSetting packetProcessRate = new SliderSetting(
		"伺服器處理速率 (Packet Rate)", "用於【自動】模式。伺服器每秒能處理的封包數。根據日誌，7000包約需450ms，速率約為15500。", 15500.0,
		5000.0, 50000.0, 500.0, ValueDisplay.INTEGER);
		
	private final SliderSetting delayMultiplier = new SliderSetting(
		"延遲倍率 (Delay Multiplier)", "用於【延遲計算】模式。微調預判延遲。", 1.0,
		0.0, 10.0, 0.05, ValueDisplay.DECIMAL);

	private final SliderSetting predictMovement = new SliderSetting(
		"移動預判強度 (Prediction)", "用於【精確微調】模式。控制動態移動預判強度。", 1.0,
		0, 2, 0.05, ValueDisplay.PERCENTAGE);
	
	private final SliderSetting customVelocityMulti = new SliderSetting(
		"初速度倍率 (Velocity Multi)", "用於【精確微調】模式。修正拋物線計算。", 10.0, 
		0.1, 50.0, 0.1, ValueDisplay.DECIMAL);
	

	private final CheckboxSetting autoShoot = new CheckboxSetting(
		"近防砲自動開火 (Auto CIWS)", "當周圍有目標時，自動為您拉弓，並在蓄力滿 (100%) 時自動發射。", false);
		
	private final SliderSetting shootInterval = new SliderSetting(
		"發射總間隔 (Shoot Interval)", "兩次自動發射之間的總時間(秒)。系統會在拉滿弓後繼續按住，直到總時間達到此設定值才鬆手。最短 1 秒。", 1.0,
		1.0, 10.0, 0.1, ValueDisplay.DECIMAL);

	private final SliderSetting drawDelay = new SliderSetting(
		"拉弓延遲 (Draw Delay)", "射出箭矢後，等待多久(秒)才開始拉下一發。", 0.0,
		0.0, 5.0, 0.1, ValueDisplay.DECIMAL);
		
	private final EntityFilterList entityFilters =
		EntityFilterList.genericCombat();
	
	private final ColorSetting color =
		new ColorSetting("ESP 顏色", "框住鎖定目標的方框顏色。", Color.RED);
	
	private Entity target;
	private float chargeFraction;
	private int holdTimer = 0;
	private int drawTimer = 0;
	
	public NeoBowKillHack()
	{
		super("NeoBowKill");
		
		setCategory(Category.COMBAT);
		addSetting(priority);
		addSetting(aimMode);
		addSetting(packets);
		addSetting(packetProcessRate);
		addSetting(delayMultiplier);
		addSetting(predictMovement);
		addSetting(customVelocityMulti);
		addSetting(autoShoot);
		addSetting(shootInterval);
		addSetting(drawDelay);
		
		entityFilters.forEach(this::addSetting);
		
		addSetting(color);
	}
	
	@Override
	protected void onEnable()
	{
		// disable conflicting hacks
		WURST.getHax().neoBowAimbotHack.setEnabled(false);
		WURST.getHax().arrowDmgHack.setEnabled(false);
		WURST.getHax().bowAimbotHack.setEnabled(false);
		
		holdTimer = 0;
		drawTimer = 0;
		
		// register event listeners
		EVENTS.add(GUIRenderListener.class, this);
		EVENTS.add(RenderListener.class, this);
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(StopUsingItemListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(GUIRenderListener.class, this);
		EVENTS.remove(RenderListener.class, this);
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(StopUsingItemListener.class, this);
		
		if(autoShoot.isChecked())
			MC.options.useKey.setPressed(false);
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
			if(autoShoot.isChecked() && MC.options.useKey.isPressed())
				MC.options.useKey.setPressed(false);
			return;
		}
		
		// check if using bow
		if(item instanceof BowItem && !MC.options.useKey.isPressed()
			&& !player.isUsingItem() && !autoShoot.isChecked())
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
		{
			if(autoShoot.isChecked() && MC.options.useKey.isPressed())
				MC.options.useKey.setPressed(false);
			return;
		}
		
		// calculate base velocity fraction (0.0 to 1.0) based on charge
		chargeFraction = (72000 - player.getItemUseTimeLeft()) / 20F;
		chargeFraction =
			(chargeFraction * chargeFraction + chargeFraction * 2) / 3;
		if(chargeFraction > 1)
			chargeFraction = 1;
			
		// Auto CIWS Logic
		if(autoShoot.isChecked())
		{
			// Calculate how many ticks to hold AFTER fully charged (1 sec = 20 ticks)
			double holdTimeSec = shootInterval.getValue() - 1.0;
			if(holdTimeSec < 0) holdTimeSec = 0;
			int maxHoldTicks = (int)(holdTimeSec * 20.0);
			
			if(item instanceof BowItem)
			{
				if(!player.isUsingItem())
				{
					if(drawTimer > 0) {
						drawTimer--;
					} else {
						MC.options.useKey.setPressed(true);
						MC.interactionManager.interactItem(player, Hand.MAIN_HAND);
						holdTimer = 0;
					}
				}
				else if(player.isUsingItem() && chargeFraction >= 1.0f)
				{
					if(holdTimer < maxHoldTicks) {
						holdTimer++;
					} else {
						MC.options.useKey.setPressed(false);
						MC.interactionManager.stopUsingItem(player);
						holdTimer = 0;
						drawTimer = (int)(drawDelay.getValue() * 20.0);
					}
				}
			}
			else if(item instanceof CrossbowItem)
			{
				boolean charged = CrossbowItem.isCharged(stack);
				if(!charged)
				{
					if(!player.isUsingItem())
					{
						if(drawTimer > 0) {
							drawTimer--;
						} else {
							MC.options.useKey.setPressed(true);
							MC.interactionManager.interactItem(player, Hand.MAIN_HAND);
							holdTimer = 0;
						}
					}
					else if(player.isUsingItem() && chargeFraction >= 1.0f)
					{
						if(holdTimer < maxHoldTicks) {
							holdTimer++;
						} else {
							MC.options.useKey.setPressed(false);
							MC.interactionManager.stopUsingItem(player);
							holdTimer = 0;
						}
					}
				}
				else
				{
					// Shoot crossbow
					if(holdTimer < maxHoldTicks) {
						holdTimer++;
					} else {
						MC.options.useKey.setPressed(false);
						MC.interactionManager.interactItem(player, player.getActiveHand());
						holdTimer = 0;
						drawTimer = (int)(drawDelay.getValue() * 20.0);
					}
				}
			}
		}
		
		if(chargeFraction <= 0.1f)
			return; // Not drawn enough to shoot properly
			
		// --- Client-Side Aim Locking ---
		double distance = RotationUtils.getEyesPos().distanceTo(target.getBoundingBox().getCenter());
		double predictTicks = 0;
		
		switch(aimMode.getSelected())
		{
			case AUTO:
				int ping = 0;
				if(MC.getNetworkHandler() != null && MC.getNetworkHandler().getPlayerListEntry(MC.player.getUuid()) != null) {
					ping = MC.getNetworkHandler().getPlayerListEntry(MC.player.getUuid()).getLatency();
				}
				double pCount = Integer.parseInt(packets.getValue());
				predictTicks = (ping / 50.0) + (pCount / packetProcessRate.getValue()) * 20.0;
				break;
			case DELAY:
				double baseDelaySec = Integer.parseInt(packets.getValue()) / 10000.0;
				predictTicks = baseDelaySec * delayMultiplier.getValue() * 20.0;
				break;
			case PRECISE:
				float baseProjVelocity = (item instanceof CrossbowItem) ? 3.15f : 3.0f;
				float actualVelocity = baseProjVelocity * chargeFraction * (float)customVelocityMulti.getValue();
				if (actualVelocity > 0)
					predictTicks = (distance / actualVelocity) * predictMovement.getValue();
				break;
		}
		
		double targetX = target.getX() + (target.getX() - target.prevX) * predictTicks;
		double targetY = target.getY();
		if (aimMode.getSelected() != AimMode.PRECISE) {
			targetY += target.getHeight() / 2.0;
		}
		double targetZ = target.getZ() + (target.getZ() - target.prevZ) * predictTicks;
		
		double posX = targetX - player.getX();
		double posY = targetY - (player.getY() + player.getEyeHeight(player.getPose()));
		double posZ = targetZ - player.getZ();
		
		float neededYaw = (float)Math.toDegrees(Math.atan2(posZ, posX)) - 90;
		double hDistance = Math.sqrt(posX * posX + posZ * posZ);
		
		float neededPitch;
		if(aimMode.getSelected() == AimMode.PRECISE)
		{
			float baseProjVelocity = (item instanceof CrossbowItem) ? 3.15f : 3.0f;
			float actualVelocity = baseProjVelocity * chargeFraction * (float)customVelocityMulti.getValue();
			double hDistanceSq = hDistance * hDistance;
			float g = 0.05F;
			float vSq = actualVelocity * actualVelocity;
			float vPow4 = vSq * vSq;
			double root = vPow4 - g * (g * hDistanceSq + 2 * posY * vSq);
			if(root < 0 || Float.isNaN((float)root)) {
				neededPitch = (float)-Math.toDegrees(Math.atan2(posY, hDistance));
			} else {
				neededPitch = (float)-Math.toDegrees(Math.atan((vSq - Math.sqrt(root)) / (g * hDistance)));
			}
		}
		else
		{
			neededPitch = (float)-Math.toDegrees(Math.atan2(posY, hDistance));
		}
		
		// Lock the screen (non-silent aim)
		player.setYaw(neededYaw);
		player.setPitch(neededPitch);
	}
	
	@Override
	public void onStopUsingItem()
	{
		ClientPlayerEntity player = MC.player;
		ClientPlayNetworkHandler netHandler = player.networkHandler;
		
		Item item = player.getMainHandStack().getItem();
		if(!(item instanceof BowItem || item instanceof CrossbowItem))
			return;
			
		// If we don't have a valid target, we still shoot normally but with huge damage if we want.
		// We'll apply the exploit regardless of target so you can manual aim if needed.
		
		netHandler.sendPacket(
			new ClientCommandC2SPacket(player, Mode.START_SPRINTING));
		
		double x = player.getX();
		double y = player.getY();
		double z = player.getZ();
		
		int p = Integer.parseInt(packets.getValue());
		
		for(int i = 0; i < p / 2; i++)
		{
			netHandler.sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(x,
				y - 1e-10, z, true));
			netHandler.sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(x,
				y + 1e-10, z, false));
		}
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
			
		// Render prediction logic could go here
		double distance = RotationUtils.getEyesPos().distanceTo(target.getBoundingBox().getCenter());
		double predictTicks = 0;
		
		switch(aimMode.getSelected())
		{
			case AUTO:
				int ping = 0;
				if(MC.getNetworkHandler() != null && MC.getNetworkHandler().getPlayerListEntry(MC.player.getUuid()) != null) {
					ping = MC.getNetworkHandler().getPlayerListEntry(MC.player.getUuid()).getLatency();
				}
				double pCount = Integer.parseInt(packets.getValue());
				predictTicks = (ping / 50.0) + (pCount / packetProcessRate.getValue()) * 20.0;
				break;
			case DELAY:
				double baseDelaySec = Integer.parseInt(packets.getValue()) / 10000.0;
				predictTicks = baseDelaySec * delayMultiplier.getValue() * 20.0;
				break;
			case PRECISE:
				Item item = MC.player.getMainHandStack().getItem();
				float baseProjVelocity = (item instanceof CrossbowItem) ? 3.15f : 3.0f;
				float actualVelocity = baseProjVelocity * chargeFraction * (float)customVelocityMulti.getValue();
				if(actualVelocity > 0)
					predictTicks = (distance / actualVelocity) * predictMovement.getValue();
				break;
		}
		
		Box box = EntityUtils.getLerpedBox(target, partialTicks);
		Vec3d center = box.getCenter();
		
		Vec3d targetVelocity = new Vec3d(target.getX() - target.prevX,
			target.getY() - target.prevY, target.getZ() - target.prevZ);
			
		// Predicted center
		Vec3d predictedCenter = center.add(targetVelocity.multiply(predictTicks));
		
		// Shift the box to the predicted location
		Vec3d diff = predictedCenter.subtract(center);
		Box predictedBox = box.offset(diff).expand(0.05);
		
		int quadColor = color.getColorI(0.5F * chargeFraction);
		RenderUtils.drawSolidBox(matrixStack, predictedBox, quadColor, false);
		
		int lineColor = color.getColorI(0.25F * chargeFraction);
		RenderUtils.drawOutlinedBox(matrixStack, predictedBox, lineColor, false);
	}
	
	@Override
	public void onRenderGUI(DrawContext context, float partialTicks)
	{
		if(target == null)
			return;
		
		String message;
		if(chargeFraction < 1)
			message = "蓄力中 (Charging): " + (int)(chargeFraction * 100) + "%";
		else
			message = "已鎖定 (Target Locked - Kill Mode)";
		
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
