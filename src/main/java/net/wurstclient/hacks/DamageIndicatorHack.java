package net.wurstclient.hacks;

import java.awt.Color;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.RenderListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.settings.ColorSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.settings.SliderSetting.ValueDisplay;
import net.wurstclient.util.RenderUtils;
import org.joml.Matrix4f;
import net.minecraft.client.render.VertexConsumerProvider;

@SearchTags({"damage indicator", "floating damage", "genshin damage"})
public final class DamageIndicatorHack extends Hack implements UpdateListener, RenderListener
{
	private final SliderSetting textSize = new SliderSetting("文字大小 (Text Size)", "浮動數字的顯示大小。", 1.0, 0.1, 5.0, 0.1, ValueDisplay.DECIMAL);
	private final ColorSetting color = new ColorSetting("顏色 (Color)", "傷害數字的顏色", Color.RED);
	
	private final Map<UUID, Float> prevHealths = new HashMap<>();
	private final ArrayList<DamageParticle> particles = new ArrayList<>();
	
	public DamageIndicatorHack()
	{
		super("DamageIndicator");
		setCategory(Category.RENDER);
		addSetting(textSize);
		addSetting(color);
	}
	
	@Override
	protected void onEnable()
	{
		prevHealths.clear();
		particles.clear();
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(RenderListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(RenderListener.class, this);
	}
	
	@Override
	public void onUpdate()
	{
		if(MC.world == null)
			return;
			
		// Scan for health changes
		for(Entity e : MC.world.getEntities())
		{
			if(e instanceof LivingEntity && e != MC.player)
			{
				LivingEntity living = (LivingEntity)e;
				UUID uuid = living.getUuid();
				float currentHealth = living.getHealth();
				
				if(prevHealths.containsKey(uuid))
				{
					float prev = prevHealths.get(uuid);
					if(currentHealth < prev)
					{
						float damage = prev - currentHealth;
						if (damage > 0) {
							// Spawn particle
							Vec3d pos = living.getPos().add(
								(Math.random() - 0.5) * living.getWidth(),
								living.getHeight() * 0.7 + (Math.random() * 0.5),
								(Math.random() - 0.5) * living.getWidth());
							
							particles.add(new DamageParticle(damage, pos));
						}
					}
				}
				prevHealths.put(uuid, currentHealth);
			}
		}
		
		// Update particles
		Iterator<DamageParticle> it = particles.iterator();
		while(it.hasNext())
		{
			DamageParticle p = it.next();
			p.age++;
			if(p.age > p.maxAge)
				it.remove();
			else
				p.pos = p.pos.add(0, 0.05, 0); // Float up
		}
	}
	
	@Override
	public void onRender(MatrixStack matrixStack, float partialTicks)
	{
		if(particles.isEmpty() || MC.world == null)
			return;
			
		VertexConsumerProvider.Immediate vcp = RenderUtils.getVCP();
		net.minecraft.client.render.Camera camera = MC.gameRenderer.getCamera();
		Vec3d camPos = RenderUtils.getCameraPos();
		
		for(DamageParticle p : particles)
		{
			String text = String.format("%.2f", p.damage);
			
			Vec3d pos = p.pos;
			// Interp height
			pos = pos.add(0, 0.05 * partialTicks, 0);
			pos = pos.subtract(camPos);
			
			matrixStack.push();
			matrixStack.translate(pos.x, pos.y, pos.z);
			matrixStack.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(-camera.getYaw()));
			matrixStack.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(camera.getPitch()));
			
			float scale = 0.025F * textSize.getValueF();
			// 讓字體隨著距離放大，確保遠處也看得清楚 (如同 NameTags 的作法)
			double distance = MC.player.getPos().distanceTo(p.pos);
			scale *= (float) (Math.max(distance / 5.0, 1.0));
			
			matrixStack.scale(-scale, -scale, scale);
			
			int width = MC.textRenderer.getWidth(text);
			Matrix4f posMatrix = matrixStack.peek().getPositionMatrix();
			
			// Fade out effect
			int alpha = 255;
			if (p.age > p.maxAge - 10) {
				alpha = (int) (255 * ((p.maxAge - p.age) / 10.0f));
			}
			int finalColor = (color.getColor().getRGB() & 0x00FFFFFF) | (alpha << 24);
			
			MC.textRenderer.draw(text, -width / 2f, 0, finalColor, true, posMatrix, vcp, net.minecraft.client.font.TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xf000f0);
			matrixStack.pop();
		}
		
		vcp.draw();
	}
	
	private static class DamageParticle
	{
		float damage;
		Vec3d pos;
		int age = 0;
		int maxAge = 35; // 1.75 seconds
		
		public DamageParticle(float damage, Vec3d pos)
		{
			this.damage = damage;
			this.pos = pos;
		}
	}
}
