package dev.tellus.lod.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL11;

/**
 * The far land drawn into a picture of its own and laid onto the screen. Twice the size, four points to a pixel: far
 * off many faces fall into one pixel, and drawn straight they flicker and stripe. Half the size: a quarter of the
 * pixels to fill, for graphics that are short of that.
 */
final class Smoother {
    private static RenderTarget target;

    private Smoother() {}

    /** From here on everything is drawn into the picture, empty at first. */
    static void begin(RenderTarget screen, float scale) {
        int w = Math.max(1, (int) (screen.width * scale)), h = Math.max(1, (int) (screen.height * scale));
        if (target == null) {
            target = new TextureTarget(w, h, true, Minecraft.ON_OSX);
            target.setClearColor(0, 0, 0, 0);
            target.setFilterMode(GL11.GL_LINEAR);
        } else if (target.width != w || target.height != h) {
            target.resize(w, h, Minecraft.ON_OSX);
            target.setFilterMode(GL11.GL_LINEAR);
        }
        target.clear(Minecraft.ON_OSX);
        target.bindWrite(true);
    }

    /** Back to the screen, and the picture over what is there (the sky) where something was drawn. */
    static void end(RenderTarget screen, ShaderInstance shrink) {
        screen.bindWrite(true);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        // (The colour of an edge is already taken down by the part of the pixel that is empty.)
        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.setShaderTexture(0, target.getColorTextureId());
        RenderSystem.setShader(() -> shrink);
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        b.addVertex(-1, -1, 0);
        b.addVertex(1, -1, 0);
        b.addVertex(1, 1, 0);
        b.addVertex(-1, 1, 0);
        BufferUploader.drawWithShader(b.buildOrThrow());
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
    }
}
