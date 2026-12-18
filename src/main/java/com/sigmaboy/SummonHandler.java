package com.sigmaboy;

import com.sigmaboy.entity.SigmaBoyEntity;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;

/**
 * Призыв: 5 блоков шерсти в виде перевёрнутой буквы Т (три сверху, два вниз из центра).
 * Подходит шерсть любого цвета, фигура может стоять вдоль оси X или Z.
 */
public final class SummonHandler {
	private record Pending(ServerLevel level, BlockPos pos) {
	}

	// {смещение по горизонтали, смещение по вертикали} относительно центра верхней перекладины
	private static final int[][] SHAPE = {{-1, 0}, {0, 0}, {1, 0}, {0, -1}, {0, -2}};
	private static final int[][] AXES = {{1, 0}, {0, 1}};

	private static final List<Pending> PENDING = new ArrayList<>();

	private SummonHandler() {
	}

	public static void init() {
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (level instanceof ServerLevel serverLevel && player.getItemInHand(hand).is(ItemTags.WOOL)) {
				BlockPos clicked = hit.getBlockPos();
				PENDING.add(new Pending(serverLevel, clicked.relative(hit.getDirection())));
				PENDING.add(new Pending(serverLevel, clicked));
			}
			return InteractionResult.PASS;
		});

		// Блок ставится после колбэка, поэтому проверяем фигуру в конце тика.
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (PENDING.isEmpty()) {
				return;
			}
			List<Pending> copy = new ArrayList<>(PENDING);
			PENDING.clear();
			for (Pending p : copy) {
				if (p.level().getBlockState(p.pos()).is(BlockTags.WOOL)) {
					tryPattern(p.level(), p.pos());
				}
			}
		});
	}

	private static void tryPattern(ServerLevel level, BlockPos placed) {
		for (int[] axis : AXES) {
			for (int[] role : SHAPE) {
				// считаем, что только что поставленный блок — это role, и ищем центр перекладины
				int cx = placed.getX() - role[0] * axis[0];
				int cy = placed.getY() - role[1];
				int cz = placed.getZ() - role[0] * axis[1];
				if (matches(level, cx, cy, cz, axis)) {
					summon(level, cx, cy, cz, axis);
					return;
				}
			}
		}
	}

	private static boolean matches(ServerLevel level, int cx, int cy, int cz, int[] axis) {
		for (int[] s : SHAPE) {
			BlockPos p = new BlockPos(cx + s[0] * axis[0], cy + s[1], cz + s[0] * axis[1]);
			if (!level.getBlockState(p).is(BlockTags.WOOL)) {
				return false;
			}
		}
		return true;
	}

	private static void summon(ServerLevel level, int cx, int cy, int cz, int[] axis) {
		for (int[] s : SHAPE) {
			level.removeBlock(new BlockPos(cx + s[0] * axis[0], cy + s[1], cz + s[0] * axis[1]), false);
		}
		double x = cx + 0.5;
		double y = cy - 2;
		double z = cz + 0.5;

		LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level, EntitySpawnReason.TRIGGERED);
		if (bolt != null) {
			bolt.setPos(x, y, z);
			bolt.setVisualOnly(true);
			level.addFreshEntity(bolt);
		}

		SigmaBoyEntity boss = ModEntities.SIGMA_BOY.create(level, EntitySpawnReason.TRIGGERED);
		if (boss != null) {
			boss.setPos(x, y, z);
			level.addFreshEntity(boss);
		}

		for (ServerPlayer player : level.players()) {
			if (player.distanceToSqr(x, y, z) < 64 * 64) {
				player.sendSystemMessage(Component.literal("§5§lСигма-бой§r§5 пробуждается..."));
			}
		}
	}
}
