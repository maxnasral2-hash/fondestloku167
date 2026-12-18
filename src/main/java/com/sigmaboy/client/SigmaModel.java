package com.sigmaboy.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;

/** Гуманоидная модель со скином 64x64 и своими позами для каждого режима босса. */
public class SigmaModel extends HumanoidModel<SigmaRenderState> {
	public SigmaModel(ModelPart root) {
		super(root);
	}

	@Override
	public void setupAnim(SigmaRenderState state) {
		super.setupAnim(state);
		float t = state.ageInTicks;

		switch (state.mode) {
			case 1 -> { // зарядка лазера: руки вперёд, как у стрелка
				rightArm.xRot = -1.5F;
				leftArm.xRot = -1.5F;
				rightArm.yRot = -0.12F;
				leftArm.yRot = 0.12F;
				rightArm.zRot = 0F;
				leftArm.zRot = 0F;
				head.xRot = -0.1F;
			}
			case 2 -> { // призыв: руки к небу
				rightArm.xRot = -2.9F + Mth.sin(t * 0.4F) * 0.15F;
				leftArm.xRot = -2.9F - Mth.sin(t * 0.4F) * 0.15F;
				rightArm.zRot = 0.35F;
				leftArm.zRot = -0.35F;
				head.xRot = -0.4F;
			}
			case 3 -> { // плач: голова вниз, руки к лицу, трясётся
				head.xRot = 0.85F;
				head.zRot = Mth.sin(t * 1.7F) * 0.07F;
				rightArm.xRot = -1.35F;
				leftArm.xRot = -1.35F;
				rightArm.yRot = -0.95F;
				leftArm.yRot = 0.95F;
				body.xRot = 0.3F;
				body.zRot = Mth.sin(t * 1.7F) * 0.03F;
			}
			case 4 -> { // вращающийся лазер: руки в стороны
				rightArm.xRot = -1.57F;
				leftArm.xRot = -1.57F;
				rightArm.yRot = -0.5F;
				leftArm.yRot = 0.5F;
				body.xRot = 0.1F;
			}
			case 5 -> { // ярость: руки разведены, дрожь
				rightArm.zRot = 1.25F + Mth.sin(t * 2.2F) * 0.15F;
				leftArm.zRot = -1.25F - Mth.sin(t * 2.2F) * 0.15F;
				rightArm.xRot = 0F;
				leftArm.xRot = 0F;
				head.xRot = -0.55F;
				body.xRot = -0.08F;
			}
			default -> { // парение
				rightArm.zRot = 0.12F + Mth.sin(t * 0.1F) * 0.06F;
				leftArm.zRot = -0.12F - Mth.sin(t * 0.1F) * 0.06F;
				rightLeg.xRot = 0.15F + Mth.sin(t * 0.1F) * 0.05F;
				leftLeg.xRot = -0.05F - Mth.sin(t * 0.1F) * 0.05F;
				body.xRot = 0.12F;
			}
		}

		hat.copyFrom(head);
	}
}
