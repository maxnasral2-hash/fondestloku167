package com.sigmaboy.entity;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Сигма-бой. Бессмертный босс: настоящее здоровье всегда полное, урон снимает "bossHp".
 * Когда bossHp доходит до нуля, босс не умирает, а плачет, открывает портал, роняет 67 алмазов и уходит.
 */
public class SigmaBoyEntity extends Monster {
	/** Общий запас прочности босса. Меняйте под свой вкус. */
	public static final float MAX_BOSS_HP = 1200F;
	public static final int DIAMONDS = 67;

	public static final int ANIM_IDLE = 0;
	public static final int ANIM_CHARGE = 1;
	public static final int ANIM_CAST = 2;
	public static final int ANIM_CRY = 3;
	public static final int ANIM_SPIN = 4;
	public static final int ANIM_RAGE = 5;

	private static final EntityDataAccessor<Integer> ANIM =
			SynchedEntityData.defineId(SigmaBoyEntity.class, EntityDataSerializers.INT);

	private enum Attack { NONE, LASER_VOLLEY, SWEEP, SPIKES, DRONES, BLINK, FAN, NOVA }

	private record Delayed(int at, Runnable action) {
	}

	private record Drone(Mob mob, int born) {
	}

	private final ServerBossEvent bossBar = new ServerBossEvent(
			Component.literal("Σ СИГМА-БОЙ Σ"), BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.NOTCHED_10);
	private final List<Delayed> delayed = new ArrayList<>();
	private final List<Drone> drones = new ArrayList<>();

	private float bossHp = MAX_BOSS_HP;
	private int phase = 1;
	private int introTicks = 90;
	private int transitionTicks = 0;
	private boolean defeated = false;
	private int defeatTicks = 0;
	private int diamondsDropped = 0;
	private Vec3 portalPos = null;

	private Attack attack = Attack.NONE;
	private Attack lastAttack = Attack.NONE;
	private int attackTick = 0;
	private int idleCooldown = 50;
	private Vec3 aimPoint = Vec3.ZERO;
	private float sweepYaw = 0F;
	private double orbit = 0;

	public SigmaBoyEntity(EntityType<? extends SigmaBoyEntity> type, Level level) {
		super(type, level);
		this.setNoGravity(true);
	}

	public static AttributeSupplier.Builder createAttributes() {
		return Monster.createMonsterAttributes()
				.add(Attributes.MAX_HEALTH, 400.0)
				.add(Attributes.MOVEMENT_SPEED, 0.3)
				.add(Attributes.FOLLOW_RANGE, 64.0)
				.add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
				.add(Attributes.ATTACK_DAMAGE, 10.0)
				.add(Attributes.SCALE, 1.6);
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(ANIM, ANIM_IDLE);
	}

	public int getAnimMode() {
		return this.entityData.get(ANIM);
	}

	private void setAnim(int mode) {
		if (this.entityData.get(ANIM) != mode) {
			this.entityData.set(ANIM, mode);
		}
	}

	// ------------------------------------------------------------------ обычные настройки сущности

	@Override
	public boolean isPushable() {
		return false;
	}

	@Override
	public boolean removeWhenFarAway(double distanceSqr) {
		return false;
	}

	@Override
	public void checkDespawn() {
		// не пропадает ни в мирном режиме, ни вдали от игрока
	}

	@Override
	public void startSeenByPlayer(ServerPlayer player) {
		super.startSeenByPlayer(player);
		bossBar.addPlayer(player);
	}

	@Override
	public void stopSeenByPlayer(ServerPlayer player) {
		super.stopSeenByPlayer(player);
		bossBar.removePlayer(player);
	}

	// ------------------------------------------------------------------ получение урона

	@Override
	public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
		if (defeated || introTicks > 0 || transitionTicks > 0) {
			return false;
		}
		if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
			return false; // /kill и пустота его не берут
		}
		Entity cause = source.getEntity();
		if (cause == null || cause == this || isDrone(cause) || isDrone(source.getDirectEntity())) {
			return false; // стихии, собственные шипы и взрывы БПЛА игнорируются
		}

		bossHp -= Mth.clamp(amount, 0.5F, 40F);
		level.playSound(null, getX(), getY(), getZ(), SoundEvents.WITHER_HURT, SoundSource.HOSTILE, 1.0F, 0.7F);
		fx(level, ParticleTypes.CRIT, getX(), getY() + 1.5, getZ(), 12, 0.5, 0.8, 0.5, 0.2);

		if (bossHp <= 0) {
			bossHp = 0;
			startDefeat();
			return false;
		}
		int newPhase = computePhase();
		if (newPhase > phase) {
			phase = newPhase;
			transitionTicks = 55;
			attack = Attack.NONE;
			attackTick = 0;
		} else if (attack == Attack.NONE && phase >= 2 && this.random.nextFloat() < 0.10F) {
			attack = Attack.BLINK; // уклоняющийся телепорт
			attackTick = 0;
		}
		return false; // настоящего урона нет: ни откидывания, ни смерти
	}

	private int computePhase() {
		float f = bossHp / MAX_BOSS_HP;
		if (f > 0.70F) return 1;
		if (f > 0.40F) return 2;
		if (f > 0.15F) return 3;
		return 4;
	}

	// ------------------------------------------------------------------ главный цикл

	@Override
	public void tick() {
		super.tick();
		if (this.level() instanceof ServerLevel serverLevel) {
			serverTick(serverLevel);
		}
	}

	private void serverTick(ServerLevel sl) {
		this.setNoGravity(true);
		this.setHealth(this.getMaxHealth());
		runDelayed();
		tickDrones(sl);
		updateBar();

		if (defeated) {
			tickDefeat(sl);
			return;
		}
		if (introTicks > 0) {
			tickIntro(sl);
			introTicks--;
			return;
		}
		if (transitionTicks > 0) {
			tickTransition(sl);
			transitionTicks--;
			return;
		}

		Player target = findTarget(sl);
		ambientFx(sl);
		if (target == null) {
			setAnim(ANIM_IDLE);
			attack = Attack.NONE;
			setDeltaMovement(getDeltaMovement().scale(0.9).add(0, Math.sin(tickCount * 0.1) * 0.004, 0));
			return;
		}

		Vec3 targetCenter = target.getBoundingBox().getCenter();

		// страховка: если улетел или застрял, возвращаемся к цели
		if (distanceToSqr(target) > 45 * 45) {
			blinkTo(sl, target.getX() + 6, target.getY() + 6, target.getZ());
		}

		// движение: кружим вокруг цели на высоте
		double radius = (attack == Attack.SPIKES ? 6.0 : 7.0 + phase);
		orbit += (attack == Attack.NONE ? 0.035 : 0.012) * (1.0 + phase * 0.15);
		Vec3 desired = target.position().add(Math.cos(orbit) * radius, 5.5, Math.sin(orbit) * radius);
		steer(desired, 0.45 + phase * 0.05);

		if (attack != Attack.SWEEP) {
			faceToward(targetCenter);
		}

		if (attack == Attack.NONE) {
			setAnim(phase >= 4 ? ANIM_RAGE : ANIM_IDLE);
			if (--idleCooldown <= 0) {
				attack = pickAttack();
				lastAttack = attack;
				attackTick = 0;
			}
		} else {
			tickAttack(sl, target, targetCenter);
		}
	}

	private void updateBar() {
		bossBar.setProgress(Mth.clamp(bossHp / MAX_BOSS_HP, 0F, 1F));
		bossBar.setColor(switch (phase) {
			case 1 -> BossEvent.BossBarColor.PURPLE;
			case 2 -> BossEvent.BossBarColor.BLUE;
			case 3 -> BossEvent.BossBarColor.RED;
			default -> BossEvent.BossBarColor.WHITE;
		});
		bossBar.setDarkenScreen(phase >= 3 && !defeated);
	}

	private Player findTarget(ServerLevel sl) {
		Player best = null;
		double bestDist = 64.0 * 64.0;
		for (ServerPlayer p : sl.players()) {
			if (p.isSpectator() || !p.isAlive()) {
				continue;
			}
			double d = p.distanceToSqr(this);
			if (d < bestDist) {
				bestDist = d;
				best = p;
			}
		}
		return best;
	}

	private Attack pickAttack() {
		List<Attack> pool = new ArrayList<>();
		pool.add(Attack.LASER_VOLLEY);
		pool.add(Attack.SPIKES);
		pool.add(Attack.BLINK);
		if (phase >= 2) {
			if (drones.size() < 6) pool.add(Attack.DRONES);
			pool.add(Attack.SWEEP);
		}
		if (phase >= 3) pool.add(Attack.FAN);
		if (phase >= 4) {
			pool.add(Attack.NOVA);
			pool.add(Attack.NOVA);
		}
		Attack pick = pool.get(this.random.nextInt(pool.size()));
		if (pick == lastAttack && pool.size() > 1) {
			pick = pool.get(this.random.nextInt(pool.size()));
		}
		return pick;
	}

	private void endAttack() {
		attack = Attack.NONE;
		attackTick = 0;
		idleCooldown = switch (phase) {
			case 1 -> 50;
			case 2 -> 36;
			case 3 -> 26;
			default -> 16;
		};
	}

	private float dmg() {
		return 6F + phase * 2F;
	}

	// ------------------------------------------------------------------ атаки

	private void tickAttack(ServerLevel sl, Player t, Vec3 tc) {
		attackTick++;
		Vec3 eye = getEyePosition();

		switch (attack) {
			case LASER_VOLLEY -> {
				setAnim(ANIM_CHARGE);
				int shots = 2 + phase;
				int charge = 24;
				if (attackTick < charge) {
					if (attackTick < charge - 8) aimPoint = tc;
					if (attackTick == 1) sound(sl, SoundEvents.BEACON_ACTIVATE, 1.5F, 1.4F);
					chargeFx(sl, eye, attackTick, charge);
				} else {
					int k = attackTick - charge;
					if (k % 7 == 0) {
						int n = k / 7;
						if (n >= shots) {
							endAttack();
						} else {
							Vec3 aim = n == 0 ? aimPoint : tc;
							fireBeam(sl, eye, aim.subtract(eye), 45, dmg(), 0.7);
							aimPoint = tc;
						}
					}
				}
			}
			case FAN -> {
				setAnim(ANIM_CHARGE);
				int charge = 30;
				if (attackTick < charge) {
					if (attackTick < charge - 6) aimPoint = tc;
					if (attackTick == 1) sound(sl, SoundEvents.BEACON_ACTIVATE, 1.5F, 1.0F);
					chargeFx(sl, eye, attackTick, charge);
				} else {
					int k = attackTick - charge;
					if (k % 12 == 0) {
						int n = k / 12;
						if (n >= 3) {
							endAttack();
						} else {
							Vec3 base = aimPoint.subtract(eye);
							for (int i = -2; i <= 2; i++) {
								fireBeam(sl, eye, base.yRot(i * 0.22F), 40, dmg(), 0.9);
							}
							aimPoint = tc;
						}
					}
				}
			}
			case SWEEP -> {
				setAnim(ANIM_SPIN);
				if (attackTick == 1) {
					sweepYaw = (float) Math.atan2(tc.z - getZ(), tc.x - getX()) - 1.2F;
					sound(sl, SoundEvents.ENDER_DRAGON_GROWL, 1.5F, 1.2F);
				}
				if (attackTick < 15) {
					chargeFx(sl, eye, attackTick, 15);
					faceYawRad(sweepYaw);
				} else {
					float yaw = sweepYaw + (attackTick - 15) * 0.075F;
					faceYawRad(yaw);
					int beams = phase >= 3 ? 2 : 1;
					if (attackTick % 2 == 0) {
						for (int b = 0; b < beams; b++) {
							double a = yaw + b * Math.PI;
							Vec3 dir = new Vec3(Math.cos(a), -0.28, Math.sin(a));
							fireBeam(sl, eye, dir, 30, dmg() * 0.6F, 1.0);
						}
					}
					if (attackTick % 10 == 0) sound(sl, SoundEvents.ENDER_DRAGON_SHOOT, 1.0F, 1.5F);
					if (attackTick > 105) endAttack();
				}
			}
			case SPIKES -> {
				setAnim(ANIM_CAST);
				if (attackTick == 1) sound(sl, SoundEvents.EVOKER_PREPARE_SUMMON, 1.5F, 0.8F);
				if (attackTick == 12) {
					sound(sl, SoundEvents.EVOKER_CAST_SPELL, 1.5F, 0.8F);
					Vec3 tp = t.position();
					Vec3 dirH = new Vec3(tp.x - getX(), 0, tp.z - getZ()).normalize();
					for (int i = 1; i <= 14; i++) {
						spike(sl, getX() + dirH.x * i * 1.7, tp.y, getZ() + dirH.z * i * 1.7, i * 2);
					}
					ring(sl, tp, 2.5, 8, 14);
					if (phase >= 2) ring(sl, tp, 5.0, 12, 20);
					if (phase >= 3) ring(sl, tp, 8.0, 16, 26);
					spike(sl, tp.x, tp.y, tp.z, 18);
					if (phase >= 3) {
						for (int i = 0; i < 18; i++) {
							double a = this.random.nextDouble() * Math.PI * 2;
							double r = 2 + this.random.nextDouble() * 9;
							spike(sl, tp.x + Math.cos(a) * r, tp.y, tp.z + Math.sin(a) * r, 10 + this.random.nextInt(30));
						}
					}
				}
				if (attackTick > 60) endAttack();
			}
			case BLINK -> {
				setAnim(ANIM_CAST);
				if (attackTick == 1) {
					sound(sl, SoundEvents.ENDERMAN_TELEPORT, 1.5F, 0.5F);
					fx(sl, ParticleTypes.PORTAL, getX(), getY() + 1.5, getZ(), 60, 0.6, 1.2, 0.6, 0.8);
				}
				if (attackTick == 10) blinkNearby(sl);
				if (attackTick >= 14) {
					endAttack();
					idleCooldown = 10;
				}
			}
			case DRONES -> {
				setAnim(ANIM_CAST);
				if (attackTick == 1) {
					sound(sl, SoundEvents.EVOKER_CAST_SPELL, 1.5F, 1.6F);
					ringFx(sl, ParticleTypes.ELECTRIC_SPARK, getX(), getY() + 1, getZ(), 2.5, 24);
				}
				if (attackTick == 20) {
					int n = Math.min(2 + phase, 8 - drones.size());
					spawnDrones(sl, t, n);
				}
				if (attackTick > 35) endAttack();
			}
			case NOVA -> {
				setAnim(ANIM_RAGE);
				int charge = 45;
				if (attackTick < charge) {
					if (attackTick == 1) sound(sl, SoundEvents.ENDER_DRAGON_GROWL, 2.0F, 0.6F);
					double r = 4.0 * (1.0 - attackTick / (double) charge) + 0.5;
					for (int i = 0; i < 8; i++) {
						Vec3 v = randomUnit().scale(r);
						fx(sl, ParticleTypes.END_ROD, eye.x + v.x, eye.y + v.y, eye.z + v.z, 1, 0, 0, 0, 0);
					}
				} else {
					int k = attackTick - charge;
					if (k % 14 == 0 && k <= 28) {
						int w = k / 14;
						sound(sl, SoundEvents.WARDEN_SONIC_BOOM, 2.0F, 1.0F);
						int rays = 24;
						for (int i = 0; i < rays; i++) {
							double a = i * Math.PI * 2 / rays + w * Math.PI / rays;
							fireBeam(sl, eye, new Vec3(Math.cos(a), -0.35, Math.sin(a)), 28, dmg(), 1.2);
							fireBeam(sl, eye, new Vec3(Math.cos(a), -0.9, Math.sin(a)), 28, dmg(), 1.2);
						}
					}
					if (k > 40) endAttack();
				}
			}
			default -> endAttack();
		}
	}

	/** Хитскан-луч: рисуем частицами и бьём всех живых на пути. */
	private void fireBeam(ServerLevel sl, Vec3 from, Vec3 dir, double range, float damage, double step) {
		Vec3 d = dir.normalize();
		Vec3 to = from.add(d.scale(range));
		BlockHitResult hit = sl.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
		Vec3 end = hit.getType() == HitResult.Type.MISS ? to : hit.getLocation();
		double len = end.distanceTo(from);

		int i = 0;
		for (double s = 0; s <= len; s += step) {
			Vec3 p = from.add(d.scale(s));
			fx(sl, ParticleTypes.END_ROD, p.x, p.y, p.z, 1, 0, 0, 0, 0);
			if (i++ % 3 == 0) {
				fx(sl, phase >= 3 ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.ELECTRIC_SPARK, p.x, p.y, p.z, 1, 0.05, 0.05, 0.05, 0.01);
			}
		}
		fx(sl, ParticleTypes.EXPLOSION, end.x, end.y, end.z, 1, 0, 0, 0, 0);
		fx(sl, ParticleTypes.LARGE_SMOKE, end.x, end.y, end.z, 4, 0.2, 0.2, 0.2, 0.02);

		AABB box = new AABB(from, end).inflate(1.0);
		for (LivingEntity e : sl.getEntitiesOfClass(LivingEntity.class, box)) {
			if (e == this || isDrone(e)) continue;
			if (e.getBoundingBox().inflate(0.35).clip(from, end).isPresent()) {
				e.hurtServer(sl, sl.damageSources().mobAttack(this), damage);
			}
		}
		if (step < 1.0) sound(sl, SoundEvents.ENDER_DRAGON_SHOOT, 0.8F, 1.8F);
	}

	private void chargeFx(ServerLevel sl, Vec3 eye, int tick, int total) {
		double r = 2.5 * (1.0 - tick / (double) total) + 0.3;
		for (int i = 0; i < 4; i++) {
			Vec3 v = randomUnit().scale(r);
			fx(sl, ParticleTypes.END_ROD, eye.x + v.x, eye.y + v.y, eye.z + v.z, 1, 0, 0, 0, 0);
		}
		if (tick % 4 == 0) {
			fx(sl, ParticleTypes.ELECTRIC_SPARK, eye.x, eye.y, eye.z, 6, 0.4, 0.4, 0.4, 0.3);
		}
	}

	// ------------------------------------------------------------------ шипы, телепорт, БПЛА

	private void spike(ServerLevel sl, double x, double y, double z, int delay) {
		double gy = groundAt(sl, x, y, z);
		fx(sl, ParticleTypes.SOUL_FIRE_FLAME, x, gy + 0.1, z, 6, 0.25, 0.05, 0.25, 0.01);
		after(delay, () -> {
			Entity fangs = EntityType.EVOKER_FANGS.create(sl, EntitySpawnReason.TRIGGERED);
			if (fangs != null) {
				fangs.setPos(x, gy, z);
				fangs.setYRot(this.random.nextFloat() * 360F);
				sl.addFreshEntity(fangs);
			}
		});
	}

	private void ring(ServerLevel sl, Vec3 center, double radius, int count, int delay) {
		for (int i = 0; i < count; i++) {
			double a = i * Math.PI * 2 / count;
			spike(sl, center.x + Math.cos(a) * radius, center.y, center.z + Math.sin(a) * radius, delay + i);
		}
	}

	private double groundAt(ServerLevel sl, double x, double y, double z) {
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(Mth.floor(x), Mth.floor(y) + 3, Mth.floor(z));
		for (int i = 0; i < 12; i++) {
			if (!sl.getBlockState(m).getCollisionShape(sl, m).isEmpty()) {
				return m.getY() + 1;
			}
			m.move(0, -1, 0);
		}
		return y;
	}

	private void blinkNearby(ServerLevel sl) {
		for (int i = 0; i < 16; i++) {
			double a = this.random.nextDouble() * Math.PI * 2;
			double r = 5 + this.random.nextDouble() * 5;
			double nx = getX() + Math.cos(a) * r;
			double ny = getY() + (this.random.nextDouble() - 0.3) * 4;
			double nz = getZ() + Math.sin(a) * r;
			AABB bb = getBoundingBox().move(nx - getX(), ny - getY(), nz - getZ());
			if (!sl.noCollision(this, bb)) {
				continue;
			}
			blinkTo(sl, nx, ny, nz);
			return;
		}
	}

	private void blinkTo(ServerLevel sl, double nx, double ny, double nz) {
		double ox = getX(), oy = getY(), oz = getZ();
		for (int s = 0; s <= 10; s++) {
			double f = s / 10.0;
			fx(sl, ParticleTypes.PORTAL, ox + (nx - ox) * f, oy + 1.5 + (ny - oy) * f, oz + (nz - oz) * f, 4, 0.2, 0.4, 0.2, 0.3);
		}
		setPos(nx, ny, nz);
		setDeltaMovement(Vec3.ZERO);
		fx(sl, ParticleTypes.REVERSE_PORTAL, nx, ny + 1.5, nz, 50, 0.5, 1.0, 0.5, 0.2);
		sound(sl, SoundEvents.ENDERMAN_TELEPORT, 1.5F, 1.0F);
	}

	private void spawnDrones(ServerLevel sl, Player target, int n) {
		for (int i = 0; i < n; i++) {
			Entity e = EntityType.VEX.create(sl, EntitySpawnReason.TRIGGERED);
			if (!(e instanceof Mob m)) {
				continue;
			}
			double a = i * Math.PI * 2 / Math.max(n, 1);
			m.setPos(getX() + Math.cos(a) * 2.5, getY() + 1.5, getZ() + Math.sin(a) * 2.5);
			m.setCustomName(Component.literal("БПЛА-" + (100 + this.random.nextInt(900))));
			m.setCustomNameVisible(true);
			m.setPersistenceRequired();
			m.setGlowingTag(true);
			m.setTarget(target);
			sl.addFreshEntity(m);
			drones.add(new Drone(m, tickCount));
			fx(sl, ParticleTypes.ELECTRIC_SPARK, m.getX(), m.getY(), m.getZ(), 15, 0.3, 0.3, 0.3, 0.2);
		}
	}

	private boolean isDrone(Entity e) {
		if (e == null) return false;
		for (Drone d : drones) {
			if (d.mob() == e) return true;
		}
		return false;
	}

	private void tickDrones(ServerLevel sl) {
		Iterator<Drone> it = drones.iterator();
		while (it.hasNext()) {
			Drone d = it.next();
			Mob m = d.mob();
			if (!m.isAlive()) {
				it.remove();
				continue;
			}
			LivingEntity t = m.getTarget();
			if (t == null || !t.isAlive()) {
				m.setTarget(findTarget(sl));
				t = m.getTarget();
			}
			boolean expired = tickCount - d.born() > 240;
			boolean hit = t != null && m.distanceToSqr(t) < 2.6 * 2.6;
			if (expired || hit) {
				sl.explode(m, m.getX(), m.getY(), m.getZ(), 1.8F, Level.ExplosionInteraction.NONE);
				m.discard();
				it.remove();
			} else if (tickCount % 2 == 0) {
				fx(sl, ParticleTypes.ELECTRIC_SPARK, m.getX(), m.getY() + 0.3, m.getZ(), 1, 0.1, 0.1, 0.1, 0.02);
			}
		}
	}

	private void clearDrones() {
		for (Drone d : drones) {
			d.mob().discard();
		}
		drones.clear();
	}

	// ------------------------------------------------------------------ вступление и смена фаз

	private void tickIntro(ServerLevel sl) {
		int t = 90 - introTicks;
		setAnim(ANIM_CAST);
		setDeltaMovement(0, t < 60 ? 0.05 : 0, 0);
		fx(sl, ParticleTypes.END_ROD, getX(), getY() + 1, getZ(), 4, 0.6, 1.5, 0.6, 0.05);
		fx(sl, ParticleTypes.SOUL_FIRE_FLAME, getX(), getY(), getZ(), 3, 1.2, 0.1, 1.2, 0.02);
		if (t == 0) {
			sound(sl, SoundEvents.WITHER_SPAWN, 2.0F, 0.8F);
		}
		if (t == 40) {
			lightning(sl, getX() + 4, getY(), getZ());
			lightning(sl, getX() - 4, getY(), getZ());
		}
		if (t == 60) {
			sound(sl, SoundEvents.ENDER_DRAGON_GROWL, 3.0F, 0.7F);
			ringFx(sl, ParticleTypes.END_ROD, getX(), getY() + 0.5, getZ(), 3.0, 40);
		}
		if (t == 89) {
			shockwave(sl, 14, 8F);
			sendNearby(sl, Component.literal("§5Сигма-бой: §f«Кто посмел меня разбудить?»"));
		}
	}

	private void tickTransition(ServerLevel sl) {
		int t = 55 - transitionTicks;
		setAnim(ANIM_RAGE);
		setDeltaMovement(getDeltaMovement().scale(0.5).add(0, 0.01, 0));
		fx(sl, ParticleTypes.ELECTRIC_SPARK, getX(), getY() + 1.5, getZ(), 10, 0.7, 1.2, 0.7, 0.4);
		if (t == 0) {
			sound(sl, SoundEvents.ENDER_DRAGON_GROWL, 3.0F, 0.6F);
			lightning(sl, getX(), getY(), getZ());
			String line = switch (phase) {
				case 2 -> "«Хм... неплохо. Теперь серьёзно.»";
				case 3 -> "«Ты разозлил сигму!»";
				default -> "«СИГМА-РЕЖИМ АКТИВИРОВАН!»";
			};
			sendNearby(sl, Component.literal("§5Сигма-бой: §f" + line));
		}
		if (t == 54) {
			shockwave(sl, 16, 6F + phase * 2F);
			ringFx(sl, ParticleTypes.CLOUD, getX(), getY(), getZ(), 5.0, 48);
		}
	}

	private void shockwave(ServerLevel sl, double radius, float damage) {
		sound(sl, SoundEvents.LIGHTNING_BOLT_IMPACT, 3.0F, 0.6F);
		for (int r = 1; r <= 4; r++) {
			ringFx(sl, ParticleTypes.EXPLOSION, getX(), getY(), getZ(), r * radius / 4.0, 8 * r);
		}
		for (ServerPlayer p : sl.players()) {
			double d = p.distanceTo(this);
			if (d < radius) {
				p.hurtServer(sl, sl.damageSources().mobAttack(this), damage);
				Vec3 away = new Vec3(p.getX() - getX(), 0, p.getZ() - getZ()).normalize();
				p.push(away.x * 1.6, 0.7, away.z * 1.6);
			}
		}
	}

	// ------------------------------------------------------------------ поражение, слёзы, портал

	private void startDefeat() {
		defeated = true;
		defeatTicks = 0;
		attack = Attack.NONE;
		clearDrones();
		delayed.clear();
		setAnim(ANIM_CRY);
		bossBar.setName(Component.literal("Сигма-бой плачет..."));
		bossBar.setProgress(0F);
	}

	private void tickDefeat(ServerLevel sl) {
		int t = defeatTicks++;
		bossBar.setProgress(0F);
		bossBar.setDarkenScreen(false);

		if (t < 140) {
			setAnim(ANIM_CRY);
			// медленно опускается на землю
			double floor = floorY(sl);
			Vec3 desired = new Vec3(getX(), floor + 0.1, getZ());
			steer(desired, 0.15);
			// слёзы
			if (t % 2 == 0) {
				double yaw = Math.toRadians(getYRot());
				double ox = -Math.sin(yaw) * 0.25, oz = Math.cos(yaw) * 0.25;
				for (int side = -1; side <= 1; side += 2) {
					double sx = Math.cos(yaw) * 0.2 * side * 1.6;
					double sz = Math.sin(yaw) * 0.2 * side * 1.6;
					fx(sl, ParticleTypes.FALLING_WATER, getX() + ox + sx, getY() + getEyeHeight() - 0.1, getZ() + oz + sz, 4, 0.05, 0.0, 0.05, 0.0);
					fx(sl, ParticleTypes.SPLASH, getX() + ox + sx, getY() + getEyeHeight() - 0.3, getZ() + oz + sz, 2, 0.05, 0.1, 0.05, 0.1);
				}
			}
			if (t % 25 == 0) {
				sound(sl, SoundEvents.VILLAGER_NO, 1.5F, 0.5F);
			}
			if (t == 0) {
				sound(sl, SoundEvents.ENDER_DRAGON_DEATH, 2.5F, 1.3F);
				fx(sl, ParticleTypes.EXPLOSION_EMITTER, getX(), getY() + 1.5, getZ(), 1, 0, 0, 0, 0);
				sendNearby(sl, Component.literal("§5Сигма-бой: §f«Я... проиграл...»"));
			}
			if (t == 50) sendNearby(sl, Component.literal("§5Сигма-бой: §f«Даже сигмы иногда плачут...»"));
			if (t == 100) sendNearby(sl, Component.literal("§5Сигма-бой: §f«Я ухожу. Но я ещё вернусь.»"));
		} else {
			// портал открывается перед боссом
			if (portalPos == null) {
				double yaw = Math.toRadians(getYRot());
				portalPos = new Vec3(getX() - Math.sin(yaw) * 4, getY() + 1.2, getZ() + Math.cos(yaw) * 4);
				sound(sl, SoundEvents.END_PORTAL_SPAWN, 3.0F, 1.0F);
			}
			portalFx(sl, portalPos, Math.min(1.6, (t - 140) / 30.0 * 1.6));

			if (t < 200) {
				setAnim(ANIM_CRY);
			} else {
				setAnim(ANIM_IDLE);
			}
			// бредёт к порталу
			steer(new Vec3(portalPos.x, portalPos.y - 1.0, portalPos.z), 0.12);
			faceToward(portalPos);

			// выронил алмазы
			if (t >= 200 && diamondsDropped < DIAMONDS) {
				for (int i = 0; i < 4 && diamondsDropped < DIAMONDS; i++) {
					ItemEntity item = new ItemEntity(sl, getX(), getY() + 1.4, getZ(), new ItemStack(Items.DIAMOND));
					item.setDeltaMovement(
							(this.random.nextDouble() - 0.5) * 0.35,
							0.25 + this.random.nextDouble() * 0.25,
							(this.random.nextDouble() - 0.5) * 0.35);
					item.setDefaultPickUpDelay();
					sl.addFreshEntity(item);
					diamondsDropped++;
				}
				fx(sl, ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 1.5, getZ(), 6, 0.5, 0.5, 0.5, 0.1);
				if (t % 3 == 0) sound(sl, SoundEvents.AMETHYST_BLOCK_CHIME, 1.0F, 1.5F);
			}

			// уход
			if (t >= 225 && diamondsDropped >= DIAMONDS) {
				fx(sl, ParticleTypes.PORTAL, getX(), getY() + 1.5, getZ(), 120, 0.6, 1.2, 0.6, 1.0);
				fx(sl, ParticleTypes.EXPLOSION_EMITTER, portalPos.x, portalPos.y, portalPos.z, 1, 0, 0, 0, 0);
				sound(sl, SoundEvents.ENDERMAN_TELEPORT, 2.0F, 0.5F);
				sendNearby(sl, Component.literal("§7Сигма-бой ушёл в портал, оставив 67 алмазов."));
				bossBar.removeAllPlayers();
				this.discard();
			}
		}
	}

	private void portalFx(ServerLevel sl, Vec3 center, double radius) {
		// вертикальное кольцо портала, повёрнутое лицом к боссу
		double yaw = Math.toRadians(getYRot());
		double rx = Math.cos(yaw), rz = Math.sin(yaw);
		for (int i = 0; i < 20; i++) {
			double a = tickCount * 0.15 + i * Math.PI * 2 / 20;
			double h = Math.cos(a) * radius * 1.4;
			double w = Math.sin(a) * radius;
			fx(sl, ParticleTypes.PORTAL, center.x + rx * w, center.y + h, center.z + rz * w, 1, 0, 0, 0, 0.1);
			if (i % 4 == 0) {
				fx(sl, ParticleTypes.REVERSE_PORTAL, center.x + rx * w, center.y + h, center.z + rz * w, 1, 0, 0, 0, 0.02);
			}
		}
		fx(sl, ParticleTypes.PORTAL, center.x, center.y, center.z, 6, radius * 0.4, radius * 0.9, radius * 0.4, 0.3);
	}

	private double floorY(ServerLevel sl) {
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(getBlockX(), getBlockY(), getBlockZ());
		for (int i = 0; i < 48; i++) {
			if (!sl.getBlockState(m).getCollisionShape(sl, m).isEmpty()) {
				return m.getY() + 1;
			}
			m.move(0, -1, 0);
		}
		return getY();
	}

	// ------------------------------------------------------------------ вспомогательное

	private void ambientFx(ServerLevel sl) {
		if (tickCount % 2 != 0) return;
		double a = tickCount * 0.25;
		double x = getX() + Math.cos(a) * 0.9, z = getZ() + Math.sin(a) * 0.9;
		fx(sl, phase >= 3 ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.END_ROD, x, getY() + 0.9 + Math.sin(a * 0.5) * 0.8, z, 1, 0, 0, 0, 0);
		if (phase >= 3) {
			fx(sl, ParticleTypes.ELECTRIC_SPARK, getX(), getY() + 1.5, getZ(), 2, 0.6, 1.0, 0.6, 0.2);
		}
	}

	private void steer(Vec3 desired, double maxSpeed) {
		Vec3 diff = desired.subtract(position());
		double len = diff.length();
		Vec3 v = getDeltaMovement().scale(0.8);
		if (len > 0.01) {
			v = v.add(diff.scale(1.0 / len).scale(Math.min(len * 0.06, maxSpeed)));
		}
		setDeltaMovement(v);
	}

	private void faceToward(Vec3 p) {
		double dx = p.x - getX();
		double dz = p.z - getZ();
		double dy = p.y - getEyeY();
		float yaw = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90F;
		float pitch = (float) -(Mth.atan2(dy, Math.sqrt(dx * dx + dz * dz)) * (180.0 / Math.PI));
		float newYaw = Mth.rotLerp(0.35F, getYRot(), yaw);
		setYRot(newYaw);
		setXRot(Mth.clamp(pitch, -60F, 60F));
		setYHeadRot(newYaw);
		setYBodyRot(newYaw);
	}

	private void faceYawRad(float rad) {
		float yaw = (float) Math.toDegrees(rad) - 90F;
		setYRot(yaw);
		setXRot(20F);
		setYHeadRot(yaw);
		setYBodyRot(yaw);
	}

	private Vec3 randomUnit() {
		Vec3 v = new Vec3(this.random.nextGaussian(), this.random.nextGaussian(), this.random.nextGaussian());
		return v.normalize();
	}

	private void ringFx(ServerLevel sl, ParticleOptions p, double x, double y, double z, double radius, int count) {
		for (int i = 0; i < count; i++) {
			double a = i * Math.PI * 2 / count;
			fx(sl, p, x + Math.cos(a) * radius, y, z + Math.sin(a) * radius, 1, 0, 0.05, 0, 0.02);
		}
	}

	private void lightning(ServerLevel sl, double x, double y, double z) {
		LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(sl, EntitySpawnReason.TRIGGERED);
		if (bolt != null) {
			bolt.setPos(x, y, z);
			bolt.setVisualOnly(true);
			sl.addFreshEntity(bolt);
		}
	}

	private void sendNearby(ServerLevel sl, Component message) {
		for (ServerPlayer p : sl.players()) {
			if (p.distanceToSqr(this) < 80 * 80) {
				p.sendSystemMessage(message);
			}
		}
	}

	private void sound(ServerLevel sl, SoundEvent event, float volume, float pitch) {
		sl.playSound(null, getX(), getY(), getZ(), event, SoundSource.HOSTILE, volume, pitch);
	}

	private void fx(ServerLevel sl, ParticleOptions p, double x, double y, double z,
			int count, double dx, double dy, double dz, double speed) {
		sl.sendParticles(p, x, y, z, count, dx, dy, dz, speed);
	}

	private void after(int ticks, Runnable action) {
		delayed.add(new Delayed(tickCount + ticks, action));
	}

	private void runDelayed() {
		if (delayed.isEmpty()) return;
		List<Delayed> due = new ArrayList<>();
		delayed.removeIf(d -> {
			if (tickCount >= d.at()) {
				due.add(d);
				return true;
			}
			return false;
		});
		for (Delayed d : due) {
			d.action().run();
		}
	}
}
