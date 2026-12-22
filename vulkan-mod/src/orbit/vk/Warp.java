package orbit.vk;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import net.minecraft.class_310;
import net.minecraft.class_315;
import net.minecraft.class_4184;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.framebuffer.SwapChain;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import net.vulkanmod.vulkan.texture.SamplerManager;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Orbit Warp: pictures between the frames. A real frame takes the game 0.3 ms at best and 5-50 ms when it hitches, and
 * until it is there the screen shows an old view, however fast the mouse turns. A turn needs no new frame though: every
 * pixel keeps its colour and only moves, by an amount that depends on nothing but the angle. So whenever the hand-off
 * thread ({@link Hand}) has nothing to hand over, it reads the mouse again, turns the last frame's world to where the
 * camera points now, and shows that.
 *
 *  - The world is copied just before the hand is drawn, the whole frame at its end. In between, the frame's alpha (which
 *    nobody looks at) is set to 0, so hand and HUD leave behind how much of each pixel they cover: they stay put, exact.
 *  - Only a picture that differs from the one on screen is made: with the mouse still there are none.
 *  - Only under 400 FPS. With an 8000 Hz mouse all this cost 12% of 3,500 FPS and a fifth of the 1% low (2026-12-22), and
 *    at that speed there is nothing to fill in. A PC with 140 FPS shows a thousand views a second instead.
 *  - Real frames always go first, and nothing is copied while the mouse rests. Copying costs 0.05 ms, so at high FPS only
 *    every few frames are: turning a picture 4 ms old instead of 0.3 ms makes no difference one could see.
 * They are not frames, and the game's FPS counter does not count them. The camera is always right; what walks around in the world moves at the rate of the real frames. Off: Right Shift > Performance > Orbit Warp, or -Dorbit.vk.warp=off.
 */
public final class Warp {
    private Warp() {}
    static final boolean OFF = "off".equals(System.getProperty("orbit.vk.warp"));
    /** A frame's pictures are copied at most this often; and a turned picture is shown when there was none for this long. */
    private static final long COPY = Long.getLong("orbit.vk.warp.copy", 4000) * 1000, GAP = Long.getLong("orbit.vk.warp.gap", 700) * 1000;
    static boolean paused;   // bench
    private static final boolean COPIES = Boolean.getBoolean("orbit.vk.warp.copies");   // bench: only the copies, no pictures
    private static final boolean GREEDY = Boolean.getBoolean("orbit.vk.warp.greedy");
    private static final float MOST = 25;   // degrees: more than that shows too much of what the last frame never saw

    record Point(double x, double y) {}
    /** Where a frame looked, and how to get from there to where the mouse is now. */
    static final class Cam {
        double mx, my, gx, gy;     // the mouse as this frame knew it, degrees per mouse count
        float pitch; long gap;     // least time between two pictures (the game's own FPS limit)
        boolean copied;            // its pictures are there to be turned; if not, the last frame's that were still are
        final Matrix3f lens = new Matrix3f(), unlens = new Matrix3f();   // view direction -> screen and back, view bobbing and all
    }

    static volatile Point mouse = new Point(0, 0);
    static volatile long movedAt;

    // ------------------------------------------------------------------ render thread: what the real frame leaves behind
    private static Cam cam, pending; private static boolean was; private static volatile boolean dirty; private static boolean broken, listening; private static long copiedAt, frames; private static boolean off, slow;
    /** This frame's camera, for its present; and whether the pictures it is made from have been written over. */
    static Cam take() { Cam c = pending; pending = null; return c; }
    static boolean overwritten() { boolean d = dirty; dirty = false; return d; }

    /** The world is drawn, the hand is not. */
    public static void world(class_4184 camera, Matrix4f projection) {
        cam = null;
        if (broken) return;
        class_310 mc = class_310.method_1551(); if (WarpTest.ON) WarpTest.frame(mc);
        if ((frames++ & 63) == 0) off = OFF || "off".equals(System.getProperty("orbit.warp"));   // the switch in Orbit's menu
        if (off || paused) return;
        slow = Hand.every() > (slow ? 2_000_000 : 2_500_000);
        if (!slow && WarpTest.STILL) return;
        class_315 o = mc.field_1690; Renderer r = Renderer.getInstance(); SwapChain chain = r.getSwapChain();
        boolean ok = Hand.running() && !chain.isVsync() && chain.hasImages() && r.getMainPass().getMainFramebuffer() == chain && mc.field_1755 == null && mc.method_18506() == null && mc.field_1729.method_1613() && mc.method_1569()
                && camera.method_19331() == mc.field_1724 && !camera.method_19333() && !o.field_1914 && mc.field_1773.method_62906() == null;
        orbit.vk.mixin.MouseAccessor m = (orbit.vk.mixin.MouseAccessor) mc.field_1729;
        double mx = mc.field_1729.method_1603() - m.orbit$dx(), my = mc.field_1729.method_1604() - m.orbit$dy();
        if (ok && !was) mouse = new Point(mx, my);   // the mouse was just taken from a screen: it starts from here
        was = ok;
        if (!ok) return;
        try {
            if (!listening) { listening = true; Mouse.listen(mc.method_22683().method_4490()); }
            if (!made) create(chain);
            long now = System.nanoTime();
            if (WarpTest.STILL && now - movedAt > 200_000_000L) return;
            Cam c = new Cam();
            c.mx = mx; c.my = my; cam = c;
            if (now - copiedAt < COPY) return;
            copiedAt = now;
            double e = o.method_42495().method_41753() * 0.6F + 0.2F, g = e * e * e * (mc.field_1724.method_31550() ? 1 : 8) * 0.15;   // MouseHandler.turnPlayer, Entity.turn
            c.gx = o.method_72706().method_41753() ? -g : g; c.gy = o.method_42438().method_41753() ? -g : g;
            c.pitch = camera.method_19329();
            int limit = mc.method_61964().method_61937(); c.gap = limit < 260 ? 1_000_000_000L / limit : 0;
            c.lens.set(projection.m00(), projection.m01(), projection.m03(), projection.m10(), projection.m11(), projection.m13(), projection.m20(), projection.m21(), projection.m23());
            c.lens.invert(c.unlens);
            try (MemoryStack s = MemoryStack.stackPush()) {
                VkCommandBuffer cb = Renderer.getCommandBuffer(); VulkanImage picture = chain.getColorAttachment();
                r.endRenderPass(cb);
                copy(s, cb, picture, world);
                r.getMainPass().rebindMainTarget();
                vkCmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, clearAlpha);
                vkCmdSetDepthBias(cb, 0, 0, 0);
                vkCmdDraw(cb, 3, 1, 0, 0);
                ((Bound) r).orbit$unbind();
            }
            c.copied = true;
        } catch (Throwable t) { broken = true; cam = null; System.out.println("[Orbit Vulkan] warp off: " + t); t.printStackTrace(); }
    }
    /** Renderer remembers which pipeline is bound; after one of ours it has to bind its own again. */
    public interface Bound { void orbit$unbind(); }

    /** The frame is complete (its render pass has ended). VulkanMod makes it ready for the window; ours is made ready to be copied. */
    public static void frame(VkCommandBuffer cb) {
        if (cam != null && cam.copied) try (MemoryStack s = MemoryStack.stackPush()) { copy(s, cb, Renderer.getInstance().getSwapChain().getColorAttachment(), whole); }
        pending = cam; cam = null;
    }
    private static void copy(MemoryStack s, VkCommandBuffer cb, VulkanImage from, VulkanImage to) {
        dirty = true;
        from.transitionImageLayout(s, cb, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL); to.transitionImageLayout(s, cb, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        VkImageCopy.Buffer c = VkImageCopy.calloc(1, s);
        c.srcSubresource().aspectMask(1).layerCount(1); c.dstSubresource().aspectMask(1).layerCount(1); c.extent().set(to.width, to.height, 1);
        vkCmdCopyImage(cb, from.getId(), VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.getId(), VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, c);
        to.transitionImageLayout(s, cb, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    }

    // ------------------------------------------------------------------ the hand-off thread: the pictures in between
    private static final Object LOCK = new Object();
    private static volatile Cam base; private static Point last = new Point(0, 0), at = last; private static long lastAt, asked;
    /** A real frame was shown: from here on, turn this one. null: it cannot be turned (a screen is open, the mouse rests). */
    static void show(Cam c, boolean seen) {
        synchronized (LOCK) {
            long now = System.nanoTime(), d = now - realAt; realAt = now;
            if (d < 100_000_000L) every += (d - every) / 8;
            if (c == null || c.copied) base = c;
            if (c != null) at = new Point(c.mx, c.my);
            if (seen) { lastAt = now; last = at; }
        }
    }
    /** The frame of the last {@link #show}, which came too early then, is on screen now. */
    static void seen() { synchronized (LOCK) { lastAt = System.nanoTime(); last = at; } }
    private static long realAt, every, cost = 250_000;   // the last real frame, how far apart they are, what a turned one takes this thread
    /** A real frame is never kept waiting: there is time for a picture before it comes, or it is late already. */
    private static boolean room(long now) { long due = realAt + every; return now + cost < due || now > due + every / 2; }
    /** No picture from now on, until the next real frame. */
    static void stop() { if (base != null) synchronized (LOCK) { base = null; } }

    static boolean ready() { return base != null; }

    /** Shows the last frame turned to where the mouse is now. False if there is nothing new to see (or no room). */
    static boolean turn() {
        if (base == null || COPIES) return false;
        synchronized (LOCK) {
            Cam c = base; if (c == null) return false;
            long now = System.nanoTime();
            if (now - asked > 60_000) { asked = now; Mouse.poll(); }
            if (!room(now) && WarpTest.dump == null && !GREEDY) return false;
            Point p = mouse;
            boolean dump = WarpTest.ON && WarpTest.dump != null;
            if ((p.x == last.x && p.y == last.y || now - lastAt < (GREEDY ? 0 : Math.max(GAP, c.gap))) && !dump) return false;
            float yaw = (float) ((p.x - c.mx) * c.gx), pitch = Math.clamp((float) (c.pitch + (p.y - c.my) * c.gy), -90, 90);
            if (Math.abs(yaw) > MOST || Math.abs(pitch - c.pitch) > MOST) return false;
            int i = Screen.take(false);
            if (i < 0) return false;   // none free right now, or the window changed
            try (MemoryStack s = MemoryStack.stackPush()) {
                VkCommandBuffer cb = Screen.commands();
                vkBeginCommandBuffer(cb, VkCommandBufferBeginInfo.calloc(s).sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
                draw(s, cb, i, turned(c, yaw, pitch));
                if (dump) WarpTest.copy(s, cb, Screen.window(i), Screen.width, Screen.height);
                Screen.barrier(s, cb, Screen.window(i), VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, 0, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
                vkEndCommandBuffer(cb);
                long f = Screen.fence();
                Screen.show(i, cb, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT);
                if (dump) WarpTest.save(f);
            }
            last = p; lastAt = System.nanoTime(); cost += (lastAt - now - cost) / 8;
            return true;
        }
    }

    /** From a point of the new picture to where the last frame had it, both 0..1 from the top left. */
    static Matrix3f turned(Cam c, float yaw, float pitch) {
        final float D = (float) (Math.PI / 180);
        Matrix3f before = new Matrix3f().rotateY((float) Math.PI).rotateX(-c.pitch * D), now = new Matrix3f().rotateY((float) Math.PI - yaw * D).rotateX(-pitch * D);   // Camera.setRotation, the old yaw taken as 0
        return new Matrix3f(.5f, 0, 0, 0, -.5f, 0, .5f, .5f, 1).mul(c.lens).mul(before.transpose()).mul(now).mul(c.unlens).mul(new Matrix3f(2, 0, 0, 0, -2, 0, -1, 1, 1));
    }
    private static void draw(MemoryStack s, VkCommandBuffer cb, int i, Matrix3f m) {
        int w = Screen.width, h = Screen.height;
        Screen.barrier(s, cb, Screen.window(i), VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, 0, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT);
        VkRenderingAttachmentInfo.Buffer a = VkRenderingAttachmentInfo.calloc(1, s).sType$Default().imageView(Screen.views[i]).imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        VkRenderingInfo ri = VkRenderingInfo.calloc(s).sType$Default().layerCount(1).pColorAttachments(a); ri.renderArea().extent().set(w, h);
        KHRDynamicRendering.vkCmdBeginRenderingKHR(cb, ri);
        vkCmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, turn);
        vkCmdSetViewport(cb, 0, VkViewport.calloc(1, s).width(w).height(h).maxDepth(1));
        VkRect2D.Buffer all = VkRect2D.calloc(1, s); all.extent().set(w, h); vkCmdSetScissor(cb, 0, all);
        vkCmdSetDepthBias(cb, 0, 0, 0);
        vkCmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, layout, 0, s.longs(set), null);
        ByteBuffer pc = s.malloc(48);
        pc.putFloat(m.m00).putFloat(m.m01).putFloat(m.m02).putFloat(0).putFloat(m.m10).putFloat(m.m11).putFloat(m.m12).putFloat(0).putFloat(m.m20).putFloat(m.m21).putFloat(m.m22).putFloat(0).flip();
        vkCmdPushConstants(cb, layout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, pc);
        vkCmdDraw(cb, 3, 1, 0, 0);
        KHRDynamicRendering.vkCmdEndRenderingKHR(cb);
    }
    // ------------------------------------------------------------------ what it needs on the card
    private static VkDevice device; private static boolean made;   // for this size of the window
    private static long layout, set, turn, clearAlpha; private static int format;
    private static VulkanImage world, whole; private static final long[] memory = new long[2];

    private static final String FULL = "#version 450\nlayout(location=0) out vec2 uv;\nvoid main() { uv = vec2((gl_VertexIndex << 1) & 2, gl_VertexIndex & 2); gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0); }\n";
    private static final String NOTHING = "#version 450\nlayout(location=0) in vec2 uv;\nlayout(location=0) out vec4 color;\nvoid main() { color = vec4(0.0); }\n";
    // What covers the world stays as it is; behind it, the world's old colour is taken away and the turned one put in. The
    // turned world is read with a Catmull-Rom filter (5 reads): plain bilinear would make every other picture a bit soft.
    private static final String TURN = """
            #version 450
            layout(location=0) in vec2 uv;
            layout(location=0) out vec4 color;
            layout(set=0, binding=0) uniform sampler2D world;
            layout(set=0, binding=1) uniform sampler2D whole;
            layout(push_constant) uniform P { mat3 back; };
            vec3 sharp(vec2 at) {
                vec2 size = vec2(textureSize(world, 0)), p = at * size, c = floor(p - 0.5) + 0.5, f = p - c;
                vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f)), w1 = 1.0 + f * f * (-2.5 + 1.5 * f), w2 = f * (0.5 + f * (2.0 - 1.5 * f)), w3 = f * f * (-0.5 + 0.5 * f), w12 = w1 + w2;
                vec2 t0 = (c - 1.0) / size, t3 = (c + 2.0) / size, t12 = (c + w2 / w12) / size;
                vec4 s = vec4(textureLod(world, vec2(t12.x, t0.y), 0.0).rgb, 1.0) * (w12.x * w0.y) + vec4(textureLod(world, vec2(t0.x, t12.y), 0.0).rgb, 1.0) * (w0.x * w12.y)
                       + vec4(textureLod(world, t12, 0.0).rgb, 1.0) * (w12.x * w12.y) + vec4(textureLod(world, vec2(t3.x, t12.y), 0.0).rgb, 1.0) * (w3.x * w12.y) + vec4(textureLod(world, vec2(t12.x, t3.y), 0.0).rgb, 1.0) * (w12.x * w3.y);
                return clamp(s.rgb / s.a, 0.0, 1.0);
            }
            void main() {
                vec4 now = texelFetch(whole, ivec2(gl_FragCoord.xy), 0);
                vec3 q = back * vec3(uv, 1.0);
                color = vec4(now.a > 0.996 ? now.rgb : now.rgb + (1.0 - now.a) * (sharp(clamp(q.xy / q.z, 0.0, 1.0)) - texelFetch(world, ivec2(gl_FragCoord.xy), 0).rgb), 1.0);
            }
            """;

    private static void ok(int result, String what) { if (result != VK_SUCCESS) throw new RuntimeException(what + ": " + result); }
    private static void create(SwapChain sc) {
        device = Screen.device;
        try (MemoryStack s = MemoryStack.stackPush()) {
            LongBuffer l = s.mallocLong(1);
            if (layout == 0) {
                long sampler = SamplerManager.getSampler(true, true, 0);
                VkDescriptorSetLayoutBinding.Buffer b = VkDescriptorSetLayoutBinding.calloc(2, s);
                for (int i = 0; i < 2; i++) b.get(i).binding(i).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT).pImmutableSamplers(s.longs(sampler));
                ok(vkCreateDescriptorSetLayout(device, VkDescriptorSetLayoutCreateInfo.calloc(s).sType$Default().pBindings(b), null, l), "descriptor layout"); long sl = l.get(0);
                VkPushConstantRange.Buffer pc = VkPushConstantRange.calloc(1, s).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT).size(48);
                ok(vkCreatePipelineLayout(device, VkPipelineLayoutCreateInfo.calloc(s).sType$Default().pSetLayouts(s.longs(sl)).pPushConstantRanges(pc), null, l), "pipeline layout"); layout = l.get(0);
                VkDescriptorPoolSize.Buffer ps = VkDescriptorPoolSize.calloc(1, s).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(2);
                ok(vkCreateDescriptorPool(device, VkDescriptorPoolCreateInfo.calloc(s).sType$Default().maxSets(1).pPoolSizes(ps), null, l), "descriptor pool"); long dp = l.get(0);
                ok(vkAllocateDescriptorSets(device, VkDescriptorSetAllocateInfo.calloc(s).sType$Default().descriptorPool(dp).pSetLayouts(s.longs(sl)), l), "descriptor set"); set = l.get(0);
            }
            VulkanImage like = sc.getImages().get(0);
            if (format != like.format) {
                if (turn != 0) { vkDestroyPipeline(device, turn, null); vkDestroyPipeline(device, clearAlpha, null); }
                format = like.format;
                turn = pipeline(s, "warp", TURN, 15, 0); clearAlpha = pipeline(s, "warp_alpha", NOTHING, VK_COLOR_COMPONENT_A_BIT, sc.getDepthFormat());
            }
            world = image(s, like, 0); whole = image(s, like, 1);
            VkWriteDescriptorSet.Buffer w = VkWriteDescriptorSet.calloc(2, s);
            for (int i = 0; i < 2; i++) w.get(i).sType$Default().dstSet(set).dstBinding(i).descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .pImageInfo(VkDescriptorImageInfo.calloc(1, s).imageView((i == 0 ? world : whole).getImageView()).imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));
            vkUpdateDescriptorSets(device, w, null);
            made = true;
        }
        System.out.println("[Orbit Vulkan] warp ready: " + world.width + "x" + world.height + ", " + Screen.views.length + " pictures");
    }
    private static VulkanImage image(MemoryStack s, VulkanImage like, int k) {
        LongBuffer id = s.mallocLong(1); PointerBuffer mem = s.mallocPointer(1);
        MemoryManager.getInstance().createImage(like.width, like.height, 1, 1, format, VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT, 0, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, id, mem);
        memory[k] = mem.get(0);
        VulkanImage i = new VulkanImage("Orbit warp", id.get(0), format, 1, like.width, like.height, 4, 0, VulkanImage.createImageView(id.get(0), format, 1, 1, 1));
        MemoryManager.addImage(i);   // freeImage looks its size up there
        return i;
    }
    private static long pipeline(MemoryStack s, String name, String fragment, int mask, int depth) {
        VkPipelineShaderStageCreateInfo.Buffer st = VkPipelineShaderStageCreateInfo.calloc(2, s);
        LongBuffer l = s.mallocLong(1); long[] modules = new long[2];
        for (int i = 0; i < 2; i++) {
            ByteBuffer code = SPIRVUtils.compileShader("orbit_" + name + (i == 0 ? ".vsh" : ".fsh"), i == 0 ? FULL : fragment, i == 0 ? SPIRVUtils.ShaderKind.VERTEX_SHADER : SPIRVUtils.ShaderKind.FRAGMENT_SHADER).bytecode();
            ok(vkCreateShaderModule(device, VkShaderModuleCreateInfo.calloc(s).sType$Default().pCode(code), null, l), "shader"); modules[i] = l.get(0);
            st.get(i).sType$Default().stage(i == 0 ? VK_SHADER_STAGE_VERTEX_BIT : VK_SHADER_STAGE_FRAGMENT_BIT).module(modules[i]).pName(s.UTF8("main"));
        }
        VkPipelineColorBlendAttachmentState.Buffer blend = VkPipelineColorBlendAttachmentState.calloc(1, s).colorWriteMask(mask);
        VkGraphicsPipelineCreateInfo.Buffer p = VkGraphicsPipelineCreateInfo.calloc(1, s).sType$Default().pStages(st).layout(layout).basePipelineIndex(-1)
                .pVertexInputState(VkPipelineVertexInputStateCreateInfo.calloc(s).sType$Default())
                .pInputAssemblyState(VkPipelineInputAssemblyStateCreateInfo.calloc(s).sType$Default().topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST))
                .pViewportState(VkPipelineViewportStateCreateInfo.calloc(s).sType$Default().viewportCount(1).scissorCount(1))
                .pRasterizationState(VkPipelineRasterizationStateCreateInfo.calloc(s).sType$Default().lineWidth(1).cullMode(VK_CULL_MODE_NONE).depthBiasEnable(true))
                .pMultisampleState(VkPipelineMultisampleStateCreateInfo.calloc(s).sType$Default().rasterizationSamples(1))
                .pDepthStencilState(VkPipelineDepthStencilStateCreateInfo.calloc(s).sType$Default().maxDepthBounds(1))
                .pColorBlendState(VkPipelineColorBlendStateCreateInfo.calloc(s).sType$Default().pAttachments(blend))
                .pDynamicState(VkPipelineDynamicStateCreateInfo.calloc(s).sType$Default().pDynamicStates(s.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR, VK_DYNAMIC_STATE_DEPTH_BIAS)));
        p.pNext(VkPipelineRenderingCreateInfoKHR.calloc(s).sType(KHRDynamicRendering.VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO_KHR).colorAttachmentCount(1).pColorAttachmentFormats(s.ints(format)).depthAttachmentFormat(depth));
        ok(vkCreateGraphicsPipelines(device, 0, p, null, l), "pipeline " + name);
        for (long m : modules) vkDestroyShaderModule(device, m, null);
        return l.get(0);
    }
    /** The swap chain is gone and the device idle: whatever had its size goes too. */
    static void reset() {
        stop(); pending = cam = null; dirty = false;
        if (!made) return;
        for (VulkanImage i : new VulkanImage[] { world, whole }) { vkDestroyImageView(device, i.getImageView(), null); MemoryManager.freeImage(i.getId(), memory[i == world ? 0 : 1]); }
        made = false; world = whole = null;
    }

    // ------------------------------------------------------------------ the mouse
    /** Ixeris reads the mouse on a thread of its own; without it nobody does while a frame is being made, and there is nothing to turn to. */
    private static final class Mouse {
        static void listen(long window) {
            me.decce.ixeris.core.threading.MainThreadDispatcher.runNow(() -> me.decce.ixeris.core.glfw.callback_dispatcher.CursorPosCallbackDispatcher.get(window)
                    .registerMainThreadCallback((w, x, y) -> { mouse = new Point(x, y); movedAt = System.nanoTime(); }));
        }
        static void poll() { me.decce.ixeris.core.threading.MainThreadDispatcher.requestPollEvents(); }
    }
}
