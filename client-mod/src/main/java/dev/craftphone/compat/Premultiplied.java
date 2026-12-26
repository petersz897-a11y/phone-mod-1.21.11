//? file <1.21.6
package dev.craftphone.compat;

//? if >=1.21.5
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.DestFactor;
import com.mojang.blaze3d.platform.SourceFactor;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.OptionalInt;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.UniformType;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormats;
import org.joml.Matrix4f;
//? else
//- import com.mojang.blaze3d.systems.RenderSystem;
//- import net.minecraft.client.gl.ShaderProgramKeys;
//- import net.minecraft.client.render.BufferBuilder;
//- import net.minecraft.client.render.BufferRenderer;
//- import net.minecraft.client.render.Tessellator;
//- import net.minecraft.client.render.VertexFormat;
//- import net.minecraft.client.render.VertexFormats;
//? end
//? if >=1.19.3 <1.21.5
//- import org.joml.Matrix4f;
//? elif <1.19.3
//- import net.minecraft.util.math.Matrix4f;
//? end

/** Lays a picture with premultiplied alpha over the game at once; newer versions have a pipeline for it. */
public final class Premultiplied {
    private Premultiplied() {}

    //? if >=1.21.5
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation("craftphone/premultiplied")
            .withVertexShader("core/position_tex_color").withFragmentShader("core/position_tex_color").withSampler("Sampler0")
            .withUniform("ModelViewMat", UniformType.MATRIX4X4).withUniform("ProjMat", UniformType.MATRIX4X4).withUniform("ColorModulator", UniformType.VEC4)
            .withBlend(new BlendFunction(SourceFactor.ONE, DestFactor.ONE_MINUS_SRC_ALPHA, SourceFactor.ONE, DestFactor.ONE_MINUS_SRC_ALPHA))
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).withDepthWrite(false)
            .withVertexFormat(VertexFormats.POSITION_TEXTURE_COLOR, VertexFormat.DrawMode.QUADS).build();

    /** Draws the whole texture, whose first row is the bottom one, into the rectangle. */
    public static void draw(Matrix4f pose, GpuTexture texture, int x, int y, int w, int h) {
        BufferBuilder b = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE_COLOR);
        b.vertex(pose, x, y, 0).texture(0, 1).color(-1);
        b.vertex(pose, x, y + h, 0).texture(0, 0).color(-1);
        b.vertex(pose, x + w, y + h, 0).texture(1, 0).color(-1);
        b.vertex(pose, x + w, y, 0).texture(1, 1).color(-1);
        try (BuiltBuffer built = b.end()) {
            int count = built.getDrawParameters().indexCount();
            GpuBuffer vertices = VertexFormats.POSITION_TEXTURE_COLOR.uploadImmediateVertexBuffer(built.getBuffer());
            var indices = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS);
            GpuBuffer indexBuffer = indices.getIndexBuffer(count);
            GpuTexture game = MinecraftClient.getInstance().getFramebuffer().getColorAttachment();
            try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(game, OptionalInt.empty())) {
                pass.setPipeline(PIPELINE);
                pass.setVertexBuffer(0, vertices);
                pass.setIndexBuffer(indexBuffer, indices.getIndexType());
                pass.bindSampler("Sampler0", texture);
                pass.drawIndexed(0, count);
            }
        }
    }
    //? else
//-     /** Draws the whole texture, whose first row is the bottom one, into the rectangle. */
//-     public static void draw(Matrix4f pose, GpuTexture texture, int x, int y, int w, int h) {
//-         BufferBuilder b = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE_COLOR);
//-         b.vertex(pose, x, y, 0).texture(0, 1).color(-1);
//-         b.vertex(pose, x, y + h, 0).texture(0, 0).color(-1);
//-         b.vertex(pose, x + w, y + h, 0).texture(1, 0).color(-1);
//-         b.vertex(pose, x + w, y, 0).texture(1, 1).color(-1);
//-         RenderSystem.setShader(ShaderProgramKeys.POSITION_TEX_COLOR);
//-         RenderSystem.setShaderTexture(0, texture.id());
//-         RenderSystem.enableBlend();
//-         RenderSystem.blendFuncSeparate(1, 771, 1, 771); // one, one minus source alpha
//-         RenderSystem.disableDepthTest();
//-         RenderSystem.depthMask(false);
//-         BufferRenderer.drawWithGlobalProgram(b.end());
//-         RenderSystem.depthMask(true);
//-         RenderSystem.enableDepthTest();
//-         RenderSystem.defaultBlendFunc();
//-         RenderSystem.disableBlend();
//-     }
    //? end
}
