package com.sigmaboy.client;

import net.minecraft.client.renderer.entity.state.HumanoidRenderState;

public class SigmaRenderState extends HumanoidRenderState {
	/** Режим анимации, синхронизируется с сервера (см. SigmaBoyEntity.ANIM_*). */
	public int mode;
}
