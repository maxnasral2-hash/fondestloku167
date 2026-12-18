package com.sigmaboy;

import com.sigmaboy.entity.SigmaBoyEntity;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class ModEntities {
	public static final ResourceKey<EntityType<?>> SIGMA_BOY_KEY = ResourceKey.create(
			Registries.ENTITY_TYPE, Identifier.fromNamespaceAndPath(SigmaBoyMod.MOD_ID, "sigma_boy"));

	public static final EntityType<SigmaBoyEntity> SIGMA_BOY = Registry.register(
			BuiltInRegistries.ENTITY_TYPE,
			SIGMA_BOY_KEY,
			EntityType.Builder.of(SigmaBoyEntity::new, MobCategory.MONSTER)
					.sized(0.6F, 1.95F)
					.fireImmune()
					.clientTrackingRange(12)
					.build(SIGMA_BOY_KEY));

	private ModEntities() {
	}

	public static void register() {
		FabricDefaultAttributeRegistry.register(SIGMA_BOY, SigmaBoyEntity.createAttributes());
	}
}
