package net.wurstclient.hacks;

import java.awt.Color;
import java.util.ArrayList;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.CameraTransformViewBobbingListener;
import net.wurstclient.events.RenderListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.settings.ColorSetting;
import net.wurstclient.settings.EnumSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.util.EntityUtils;
import net.wurstclient.util.RenderUtils;
import net.wurstclient.util.RenderUtils.ColoredBox;
import net.wurstclient.util.RenderUtils.ColoredPoint;
import org.joml.Matrix4f;

@SearchTags({"neo esp", "NeoESP"})
public final class NeoEspHack extends Hack implements UpdateListener,
	CameraTransformViewBobbingListener, RenderListener
{
	public enum EspType {
		BOX("方框"), OUTLINE("發光外框");
		private final String name;
		EspType(String name) { this.name = name; }
		@Override public String toString() { return name; }
	}
	
	public enum InfoPosition {
		ABOVE("上方"), BELOW("下方");
		private final String name;
		InfoPosition(String name) { this.name = name; }
		@Override public String toString() { return name; }
	}

	private final EnumSetting<EspType> espType = new EnumSetting<>("ESP類型", EspType.values(), EspType.OUTLINE);
	private final SliderSetting textSize = new SliderSetting("文字大小", 1.0, 0.1, 5.0, 0.1, net.wurstclient.settings.SliderSetting.ValueDisplay.DECIMAL);
	
	private class CategorySettings {
		public final CheckboxSetting show;
		public final ColorSetting color;
		public final CheckboxSetting tracers;
		public final CheckboxSetting showName;
		public final CheckboxSetting showHealth;
		public final CheckboxSetting showArmor;
		public final EnumSetting<InfoPosition> infoPosition;
		
		public CategorySettings(String prefix, Color defaultColor, boolean defaultShow) {
			show = new CheckboxSetting(prefix + ": 顯示", defaultShow);
			color = new ColorSetting(prefix + ": 顏色", defaultColor);
			tracers = new CheckboxSetting(prefix + ": 追蹤線", false);
			showName = new CheckboxSetting(prefix + ": 顯示名稱", true);
			showHealth = new CheckboxSetting(prefix + ": 顯示血量", true);
			showArmor = new CheckboxSetting(prefix + ": 顯示護甲", true);
			infoPosition = new EnumSetting<>(prefix + ": 資訊位置", InfoPosition.values(), InfoPosition.ABOVE);
		}
	}

	private final CategorySettings playerSettings = new CategorySettings("玩家", Color.GREEN, true);
	private final CategorySettings hostileSettings = new CategorySettings("敵對生物", Color.RED, false);
	private final CategorySettings passiveSettings = new CategorySettings("友善生物", Color.GREEN, false);
	private final CategorySettings neutralSettings = new CategorySettings("中立生物", new Color(0, 255, 255), false);
	
	private final ArrayList<LivingEntity> targets = new ArrayList<>();
	
	public NeoEspHack()
	{
		super("NeoESP");
		setCategory(Category.RENDER);
		addSetting(espType);
		addSetting(textSize);
		
		addCategorySettings(playerSettings);
		addCategorySettings(hostileSettings);
		addCategorySettings(passiveSettings);
		addCategorySettings(neutralSettings);
	}
	
	private void addCategorySettings(CategorySettings s) {
		addSetting(s.show);
		addSetting(s.color);
		addSetting(s.tracers);
		addSetting(s.showName);
		addSetting(s.showHealth);
		addSetting(s.showArmor);
		addSetting(s.infoPosition);
	}
	
	@Override
	protected void onEnable()
	{
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(CameraTransformViewBobbingListener.class, this);
		EVENTS.add(RenderListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(CameraTransformViewBobbingListener.class, this);
		EVENTS.remove(RenderListener.class, this);
	}
	
	private CategorySettings getSettings(Entity e) {
		if(e instanceof PlayerEntity) return playerSettings;
		if(e instanceof net.minecraft.entity.mob.Monster) return hostileSettings;
		if(e instanceof net.minecraft.entity.passive.PassiveEntity || e instanceof net.minecraft.entity.mob.WaterCreatureEntity) return passiveSettings;
		return neutralSettings;
	}
	
	@Override
	public void onUpdate()
	{
		targets.clear();
		
		Stream<LivingEntity> stream = StreamSupport
			.stream(MC.world.getEntities().spliterator(), false)
			.filter(LivingEntity.class::isInstance).map(e -> (LivingEntity)e)
			.filter(e -> e != MC.player)
			.filter(e -> !e.isRemoved() && e.getHealth() > 0)
			.filter(e -> getSettings(e).show.isChecked());
		
		targets.addAll(stream.collect(Collectors.toList()));
	}
	
	@Override
	public void onCameraTransformViewBobbing(CameraTransformViewBobbingEvent event)
	{
		if(playerSettings.tracers.isChecked() || hostileSettings.tracers.isChecked() || passiveSettings.tracers.isChecked() || neutralSettings.tracers.isChecked())
			event.cancel();
	}
	
	@Override
	public void onRender(MatrixStack matrixStack, float partialTicks)
	{
		if(espType.getSelected() == EspType.BOX)
		{
			ArrayList<ColoredBox> boxes = new ArrayList<>();
			for(LivingEntity e : targets)
			{
				CategorySettings s = getSettings(e);
				if(!s.show.isChecked()) continue;
				Box box = EntityUtils.getLerpedBox(e, partialTicks);
				boxes.add(new ColoredBox(box, s.color.getColor().getRGB()));
			}
			if(!boxes.isEmpty())
				RenderUtils.drawOutlinedBoxes(matrixStack, boxes, false);
		}
		
		ArrayList<ColoredPoint> ends = new ArrayList<>();
		for(LivingEntity e : targets)
		{
			CategorySettings s = getSettings(e);
			if(!s.show.isChecked() || !s.tracers.isChecked()) continue;
			Vec3d point = EntityUtils.getLerpedBox(e, partialTicks).getCenter();
			ends.add(new ColoredPoint(point, s.color.getColor().getRGB()));
		}
		if(!ends.isEmpty())
			RenderUtils.drawTracers(matrixStack, partialTicks, ends, false);
		
		net.minecraft.client.render.VertexConsumerProvider.Immediate vcp = null;
		net.minecraft.client.render.Camera camera = null;
		
		for(LivingEntity e : targets)
		{
			CategorySettings s = getSettings(e);
			if(!s.show.isChecked()) continue;
			if(!s.showName.isChecked() && !s.showHealth.isChecked() && !s.showArmor.isChecked()) continue;
			
			if (vcp == null) {
				vcp = RenderUtils.getVCP();
				camera = MC.gameRenderer.getCamera();
			}
			
			String text = "";
			if(s.showName.isChecked())
				text += e.getName().getString() + " ";
			if(s.showHealth.isChecked())
				text += "HP:" + String.format("%.1f", e.getHealth()) + " ";
			if(s.showArmor.isChecked())
				text += "AR:" + e.getArmor() + " ";
				
			text = text.trim();
			if(text.isEmpty()) continue;
			
			Vec3d pos = EntityUtils.getLerpedPos(e, partialTicks);
			if(s.infoPosition.getSelected() == InfoPosition.ABOVE)
				pos = pos.add(0, e.getHeight() + 0.9, 0);
			else
				pos = pos.add(0, -0.5, 0);
				
			Vec3d camOffset = RenderUtils.getCameraPos().negate();
			pos = pos.add(camOffset);
			
			matrixStack.push();
			matrixStack.translate(pos.x, pos.y, pos.z);
			matrixStack.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(-camera.getYaw()));
			matrixStack.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(camera.getPitch()));
			
			double distance = MC.player.distanceTo(e);
			float scale = 0.025F * textSize.getValueF();
			scale *= (float) (distance / 10.0);
			if (scale < 0.005F * textSize.getValueF()) {
				scale = 0.005F * textSize.getValueF();
			}
			matrixStack.scale(-scale, -scale, scale);
			
			int width = MC.textRenderer.getWidth(text);
			Matrix4f posMatrix = matrixStack.peek().getPositionMatrix();
			int color = s.color.getColor().getRGB();
			
			MC.textRenderer.draw(text, -width / 2f, 0, color, false, posMatrix, vcp, net.minecraft.client.font.TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xf000f0);
			matrixStack.pop();
		}
		if (vcp != null) {
			vcp.draw();
		}
	}
	
	public boolean shouldGlow(Entity e)
	{
		return isEnabled() && espType.getSelected() == EspType.OUTLINE && e instanceof LivingEntity && targets.contains(e);
	}
	
	public Color getEntityColor(Entity e)
	{
		CategorySettings s = getSettings(e);
		return s.show.isChecked() ? s.color.getColor() : null;
	}
}
