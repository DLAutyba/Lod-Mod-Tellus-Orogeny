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
import dev.tellus.lod.TellusLod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

/**
 * The far land drawn into a picture of its own and laid onto the screen. Twice the size, four points to a pixel: far
 * off many faces fall into one pixel, and drawn straight they flicker and stripe. Half the size: a quarter of the
 * pixels to fill, for graphics that are short of that.
 */
final class Smoother {
    private static RenderTarget target;

    private Smoother() {}

    private static final int SAMPLES = 4;
    /** The same with four samples to a pixel at the edges of faces, brought together at the end. */
    private static int many, colour, depth, manyWide, manyHigh;
    private static boolean smooth, cannot;

    private static boolean many(int w, int h) {
        if (cannot) return false;
        if (many != 0 && manyWide == w && manyHigh == h) return true;
        if (many == 0) {
            many = GL30.glGenFramebuffers();
            colour = GL30.glGenRenderbuffers();
            depth = GL30.glGenRenderbuffers();
        }
        manyWide = w;
        manyHigh = h;
        int samples = Math.min(SAMPLES, GL11.glGetInteger(GL30.GL_MAX_SAMPLES));
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, colour);
        GL30.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER, samples, GL11.GL_RGBA8, w, h);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, depth);
        GL30.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER, samples, GL14.GL_DEPTH_COMPONENT24, w, h);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, many);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER, colour);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, depth);
        if (samples < 2 || GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            TellusLod.LOGGER.warn("The edges of the far land cannot be smoothed here");
            cannot = true;
        }
        return !cannot;
    }

    /** Gives the pictures back to the video card. */
    static void close() {
        if (target != null) target.destroyBuffers();
        target = null;
        if (many != 0) {
            GL30.glDeleteFramebuffers(many);
            GL30.glDeleteRenderbuffers(colour);
            GL30.glDeleteRenderbuffers(depth);
        }
        many = colour = depth = 0;
    }

    /** From here on everything is drawn into the picture, empty at first; {@code edges}: with smooth edges. */
    static void begin(RenderTarget screen, float scale, boolean edges) {
        int w = Math.max(1, (int) (screen.width * scale)), h = Math.max(1, (int) (screen.height * scale));
        if (target == null) {
            target = new TextureTarget(w, h, true, Minecraft.ON_OSX);
            target.setClearColor(0, 0, 0, 0);
            target.setFilterMode(GL11.GL_LINEAR);
        } else if (target.width != w || target.height != h) {
            target.resize(w, h, Minecraft.ON_OSX);
            target.setFilterMode(GL11.GL_LINEAR);
        }
        smooth = edges && many(w, h);
        if (smooth) {
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, many);
            GlStateManager._viewport(0, 0, w, h);
            RenderSystem.depthMask(true);
            RenderSystem.clearColor(0, 0, 0, 0);
            RenderSystem.clearDepth(1);
            RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        } else {
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);
        }
    }

    /** Back to the screen, and the picture over what is there (the sky) where something was drawn. */
    static void end(RenderTarget screen, ShaderInstance shrink) {
        if (smooth) {
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, many);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
            GlStateManager._glBlitFrameBuffer(0, 0, manyWide, manyHigh, 0, 0, manyWide, manyHigh, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        }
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
