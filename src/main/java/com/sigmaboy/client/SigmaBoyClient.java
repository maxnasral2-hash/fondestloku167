package com.sigmaboy.client;

import com.sigmaboy.ModEntities;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;

public class SigmaBoyClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		EntityRendererRegistry.register(ModEntities.SIGMA_BOY, SigmaRenderer::new);
	}
}
