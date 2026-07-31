package net.wurstclient.hacks;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;
import net.wurstclient.Category;
import net.wurstclient.events.PacketInputListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;

import net.wurstclient.events.StopUsingItemListener;
import net.minecraft.item.Item;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;

public final class DebugAimbotHack extends Hack implements UpdateListener, PacketInputListener, StopUsingItemListener
{
	private final Map<UUID, LinkedList<Vec3d>> positionBuffer = new HashMap<>();
	private final Map<UUID, LinkedList<Vec3d>> afterHitBuffer = new HashMap<>();
	private final Map<UUID, LinkedList<Vec3d>> beforeHitBuffer = new HashMap<>();
	private final Map<UUID, Vec3d> hitPositions = new HashMap<>();
	private final Map<UUID, Double> hitDistances = new HashMap<>();
	private final Map<UUID, Float> prevHealths = new HashMap<>();
	
	private int recordTimer = 0;
	private UUID currentTarget = null;
	private long lastShootTime = 0;
	private long hitFlightTime = -1;
	private Vec3d lastShootPosition = null;
	
	public DebugAimbotHack()
	{
		super("DebugAimbot");
		setCategory(Category.OTHER);
	}
	
	@Override
	protected void onEnable()
	{
		positionBuffer.clear();
		afterHitBuffer.clear();
		beforeHitBuffer.clear();
		hitPositions.clear();
		hitDistances.clear();
		prevHealths.clear();
		recordTimer = 0;
		currentTarget = null;
		lastShootTime = 0;
		hitFlightTime = -1;
		lastShootPosition = null;
		
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(PacketInputListener.class, this);
		EVENTS.add(StopUsingItemListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(PacketInputListener.class, this);
		EVENTS.remove(StopUsingItemListener.class, this);
	}
	
	@Override
	public void onUpdate()
	{
		if(MC.world == null || MC.player == null)
			return;
		
		// Update position buffer for all players (last 3 seconds = 60 ticks)
		for(PlayerEntity player : MC.world.getPlayers())
		{
			if(player == MC.player) continue;
			
			UUID uuid = player.getUuid();
			positionBuffer.putIfAbsent(uuid, new LinkedList<>());
			LinkedList<Vec3d> buffer = positionBuffer.get(uuid);
			buffer.add(player.getPos());
			if(buffer.size() > 60)
				buffer.removeFirst();
				
			float currentHealth = player.getHealth();
			if(prevHealths.containsKey(uuid))
			{
				if(currentHealth < prevHealths.get(uuid) && recordTimer <= 0)
				{
					// Player took damage! Consider it a hit.
					currentTarget = uuid;
					recordTimer = 60; // 3 seconds
					hitFlightTime = lastShootTime > 0 ? System.currentTimeMillis() - lastShootTime : -1;
					
					beforeHitBuffer.put(currentTarget, new LinkedList<>(positionBuffer.getOrDefault(currentTarget, new LinkedList<>())));
					hitPositions.put(currentTarget, player.getPos());
					hitDistances.put(currentTarget, (double)MC.player.distanceTo(player));
					afterHitBuffer.put(currentTarget, new LinkedList<>());
				}
			}
			prevHealths.put(uuid, currentHealth);
		}
		
		// If we are recording a hit
		if(recordTimer > 0 && currentTarget != null)
		{
			PlayerEntity target = MC.world.getPlayerByUuid(currentTarget);
			if(target != null)
			{
				afterHitBuffer.putIfAbsent(currentTarget, new LinkedList<>());
				afterHitBuffer.get(currentTarget).add(target.getPos());
			}
			
			recordTimer--;
			if(recordTimer == 0)
			{
				saveLogFile();
				currentTarget = null;
				hitFlightTime = -1;
			}
		}
	}
	
	@Override
	public void onStopUsingItem()
	{
		if(MC.player == null) return;
		Item item = MC.player.getMainHandStack().getItem();
		if(item instanceof BowItem || item instanceof CrossbowItem)
		{
			lastShootTime = System.currentTimeMillis();
			lastShootPosition = MC.player.getPos();
		}
	}
	
	@Override
	public void onReceivedPacket(PacketInputEvent event)
	{
		Packet<?> packet = event.getPacket();
		if(packet instanceof PlaySoundS2CPacket sound)
		{
			if(SoundEvents.ENTITY_ARROW_HIT_PLAYER.equals(sound.getSound().value()) && recordTimer <= 0)
			{
				// Fallback: If health check didn't catch it but we heard the sound
				Entity aimbotTarget = WURST.getHax().neoBowAimbotHack.getTarget();
				PlayerEntity hitPlayer = null;
				
				if(aimbotTarget instanceof PlayerEntity)
				{
					hitPlayer = (PlayerEntity)aimbotTarget;
				}
				else
				{
					// Find closest player to the sound
					Vec3d soundPos = new Vec3d(sound.getX(), sound.getY(), sound.getZ());
					double minDistance = Double.MAX_VALUE;
					for(PlayerEntity p : MC.world.getPlayers())
					{
						if(p == MC.player) continue;
						double dist = p.squaredDistanceTo(soundPos);
						if(dist < minDistance)
						{
							minDistance = dist;
							hitPlayer = p;
						}
					}
				}
				
				if(hitPlayer != null)
				{
					currentTarget = hitPlayer.getUuid();
					recordTimer = 60; // 3 seconds
					
					beforeHitBuffer.put(currentTarget, new LinkedList<>(positionBuffer.getOrDefault(currentTarget, new LinkedList<>())));
					hitPositions.put(currentTarget, hitPlayer.getPos());
					hitDistances.put(currentTarget, (double)MC.player.distanceTo(hitPlayer));
					afterHitBuffer.put(currentTarget, new LinkedList<>());
				}
			}
		}
	}
	
	private void saveLogFile()
	{
		try
		{
			File logDir = new File(MC.runDirectory, "log");
			if(!logDir.exists())
				logDir.mkdirs();
			
			String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
			File logFile = new File(logDir, "debugaim" + timeStamp + ".txt");
			
			BufferedWriter writer = new BufferedWriter(new FileWriter(logFile));
			writer.write("--- DebugAimbot Log ---\n\n");
			
			// Server Status
			writer.write("Server Status:\n");
			PlayerListEntry entry = MC.getNetworkHandler().getPlayerListEntry(MC.player.getUuid());
			if(entry != null)
				writer.write("Ping (Latency): " + entry.getLatency() + " ms\n");
			else
				writer.write("Ping (Latency): Unknown\n");
			
			writer.write("\nNeoBowAimbotHack Parameters:\n");
			NeoBowAimbotHack neoAim = WURST.getHax().neoBowAimbotHack;
			writer.write("Enabled: " + neoAim.isEnabled() + "\n");
			writer.write("Priority: " + neoAim.getPriority().getSelected() + "\n");
			writer.write("PredictMovement: " + neoAim.getPredictMovement().getValue() + "\n");
			writer.write("CustomVelocityMulti: " + neoAim.getCustomVelocityMulti().getValue() + "\n");
			writer.write("SilentAim: " + neoAim.getSilentAim().isChecked() + "\n");
			
			writer.write("\nArrowDmgHack Parameters:\n");
			ArrowDmgHack arrowDmg = WURST.getHax().arrowDmgHack;
			writer.write("Enabled: " + arrowDmg.isEnabled() + "\n");
			writer.write("Packets: " + arrowDmg.getPackets().getValue() + "\n");
			writer.write("YeetTridents: " + arrowDmg.getYeetTridents().isChecked() + "\n");
			
			if(currentTarget != null)
			{
				writer.write("\n--- Hit Record ---\n");
				writer.write("Target UUID: " + currentTarget + "\n");
				if(hitFlightTime >= 0)
					writer.write("Flight Time (Shoot to Hit): " + hitFlightTime + " ms\n");
				else
					writer.write("Flight Time (Shoot to Hit): Unknown\n");
				if(lastShootPosition != null)
					writer.write("My Position at Shoot: " + lastShootPosition + "\n");
				writer.write("Distance: " + hitDistances.get(currentTarget) + " blocks\n");
				writer.write("Hit Position: " + hitPositions.get(currentTarget) + "\n");
				
				writer.write("\nTrajectory 3 Seconds BEFORE Hit:\n");
				for(Vec3d pos : beforeHitBuffer.getOrDefault(currentTarget, new LinkedList<>()))
					writer.write(pos.toString() + "\n");
					
				writer.write("\nTrajectory 3 Seconds AFTER Hit:\n");
				for(Vec3d pos : afterHitBuffer.getOrDefault(currentTarget, new LinkedList<>()))
					writer.write(pos.toString() + "\n");
			}
			
			writer.close();
		}
		catch (IOException e)
		{
			e.printStackTrace();
		}
	}
}
