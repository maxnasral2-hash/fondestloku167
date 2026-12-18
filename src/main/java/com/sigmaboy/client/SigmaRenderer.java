package com.sigmaboy.client;

import com.sigmaboy.SigmaBoyMod;
import com.sigmaboy.entity.SigmaBoyEntity;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.Identifier;

public class SigmaRenderer extends HumanoidMobRenderer<SigmaBoyEntity, SigmaRenderState, SigmaModel> {
	private static final Identifier TEXTURE =
			Identifier.fromNamespaceAndPath(SigmaBoyMod.MOD_ID, "textures/entity/sigma_boy.png");

	public SigmaRenderer(EntityRendererProvider.Context context) {
		super(context, new SigmaModel(context.bakeLayer(ModelLayers.PLAYER)), 0.7F);
	}

	@Override
	public SigmaRenderState createRenderState() {
		return new SigmaRenderState();
	}

	@Override
	public Identifier getTextureLocation(SigmaRenderState state) {
		return TEXTURE;
	}

	@Override
	public void extractRenderState(SigmaBoyEntity entity, SigmaRenderState state, float partialTick) {
		super.extractRenderState(entity, state, partialTick);
		state.mode = entity.getAnimMode();
	}
}
