package com.sigmaboy;

import net.fabricmc.api.ModInitializer;

public class SigmaBoyMod implements ModInitializer {
	public static final String MOD_ID = "sigmaboy";

	@Override
	public void onInitialize() {
		ModEntities.register();
		SummonHandler.init();
	}
}
