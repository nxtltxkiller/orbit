package orbit.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.AdviceAdapter;

/**
 * Wraps LWJGL's GLFW.glfwPollEvents() with Meter.enter()/exit() (input polls, Lunar's metric) and
 * marks every frame at RenderSystem.flipFrame() with Meter.frame(). The frame mark keeps working
 * when a mod such as Ixeris moves input polling to another thread. ASM comes from the game
 * classpath (Fabric ships it), so the agent jar holds only these few classes.
 *
 * It also passes the saves and backups folders through Dirs.real() in LevelStorage's constructor
 * (intermediary net/minecraft/class_32), so worlds are never written through a junction.
 * -Dorbit.meter=off keeps that fix but skips the meter.
 */
public final class StutterAgent {
    static final String LEVEL_STORAGE = "net/minecraft/class_32";
    // ClickableWidget.drawTextWithMargin(DrawnTextConsumer, Text, int): every button and slider label.
    static final String CLICKABLE_WIDGET = "net/minecraft/class_339";
    static final String DRAW_LABEL = "method_75799";
    // InGameHud.renderMainHud(DrawContext, RenderTickCounter): Orbit's HUD draws at its end.
    static final String IN_GAME_HUD = "net/minecraft/class_329";
    static final String RENDER_MAIN_HUD = "method_55805";
    // Mouse.onMouseButton(long window, MouseInput input, int action): exact CPS.
    static final String MOUSE = "net/minecraft/class_312";
    static final String ON_MOUSE_BUTTON = "method_1601";
    // Keyboard.onKey(long window, int action, KeyInput input): Right Shift opens the HUD editor.
    static final String KEYBOARD = "net/minecraft/class_309";
    static final String ON_KEY = "method_1466";
    // PlayerSkinTextureDownloader.registerTexture(TextureAsset, NativeImage): Orbit capes read each skin's marker.
    static final String SKIN_DOWNLOADER = "net/minecraft/class_10538";
    static final String REGISTER_SKIN = "method_65860";
    // PlayerListEntry.getSkinTextures(): Orbit capes swap the cape in.
    static final String PLAYER_LIST_ENTRY = "net/minecraft/class_640";
    static final String GET_SKIN_TEXTURES = "method_52810";
    // MinecraftClient.tick() and ClientPlayerInteractionManager.attackEntity(player, target): the fight recorder.
    static final String MINECRAFT_CLIENT = "net/minecraft/class_310";
    static final String CLIENT_TICK = "method_1574";
    static final String INTERACTION_MANAGER = "net/minecraft/class_636";
    static final String ATTACK_ENTITY = "method_2918";
    static final String NET_HANDLER = "net/minecraft/class_634", VELOCITY_UPDATE = "method_11132";   // onEntityVelocityUpdate
    // ClientConnection.channelRead0(ctx, packet): simulated singleplayer ping (Lag).
    static final String CONNECTION = "net/minecraft/class_2535", READ0 = "method_10770";

    // ShoulderParrotFeatureRenderer.render(...): the Orbit bunny and emote effects. LivingEntityRenderer.setupTransforms:
    // player backflips/spins. Mouse.onMouseScroll: the emote wheel.
    static final String SHOULDER = "net/minecraft/class_983", SHOULDER_RENDER = "method_4185";
    static final String LIVING_RENDERER = "net/minecraft/class_922", SETUP_TRANSFORMS = "method_4058";
    static final String ON_SCROLL = "method_1598";
    // CapeFeatureRenderer.render(...): live capes (Cloth) draw instead of Minecraft's stiff cape.
    static final String CAPE_FEATURE = "net/minecraft/class_972", CAPE_RENDER = "method_4177";
    // PlayerEntityModel.setAngles(state): emote body poses (Kamehameha stance, backflip tuck).
    static final String PLAYER_MODEL = "net/minecraft/class_591", SET_ANGLES = "method_62110";
    // HeldItemRenderer: horizontal karambit slash for axes (Slash).
    static final String HELD_ITEM = "net/minecraft/class_759";
    // PlayerEntityRenderer.updateRenderState(player, state, delta): Orbit mark + SR + tier on name tags (Ranked).
    static final String PLAYER_RENDERER = "net/minecraft/class_1007", PLAYER_UPDATE_STATE = "method_62604";
    // ElytraFeatureRenderer.render(...): skipped for players wearing Orbit wings (the wings take the elytra's place).
    // PlayerListHud.getPlayerName(entry): the Orbit mark before Orbit players' names in the tab list (Ranked).
    static final String PLAYER_LIST_HUD = "net/minecraft/class_355", TAB_NAME = "method_1918";
    static final String ELYTRA_FEATURE = "net/minecraft/class_979", ELYTRA_RENDER = "method_17161";
    // ChatHud.addMessage(text, signature, indicator): troll-week whispers (Troll).
    static final String CHAT_HUD = "net/minecraft/class_338", CHAT_ADD = "method_44811";
    // MessageHandler.onChatMessage(SignedMessage, GameProfile, Parameters): the verified signed sender for troll week (Troll).
    static final String MESSAGE_HANDLER = "net/minecraft/class_7594", ON_SIGNED_CHAT = "method_45748";
    // Screen.render(ctx, mouseX, mouseY, delta): the party lineup on the title, multiplayer and world screens (Party).
    static final String SCREEN = "net/minecraft/class_437", SCREEN_RENDER = "method_25394";

    // MinecraftClient.setScreen: a TitleScreen becomes Orbit's main menu (TitleMenu). SplashOverlay.render: Orbit's
    // loading screen (Splash). InactivityFpsLimiter.update + RenderSystem.limitDisplayFPS: the FPS caps and the precise
    // limiter (Perf).
    // Pack Tweaks (Tweaks): InGameOverlayRenderer.renderFireOverlay (low fire), HeldItemRenderer.renderItem (small
    // sword, low shield), ContextualBar.drawExperienceLevel's colour constant (custom XP colour).
    static final String OVERLAY = "net/minecraft/class_4603", FIRE = "method_23070", CONTEXT_BAR = "net/minecraft/class_11223", XP_TEXT = "method_70866";
    static final String SET_SCREEN = "method_1507", SPLASH = "net/minecraft/class_425", FPS_LIMITER = "net/minecraft/class_9919", LIMITER_UPDATE = "method_61937";

    /** Orbit's live HUD parts go in right before Gnetum.framebuffers().blit(guiGraphics). */
    private static MethodVisitor layerHook(MethodVisitor mv) {
        return new MethodVisitor(Opcodes.ASM9, mv) {
            @Override public void visitMethodInsn(int op, String owner, String to, String d, boolean itf) {
                if (owner.equals("me/decce/gnetum/Framebuffers") && to.equals("blit") && d.equals("(Lnet/minecraft/class_332;)V")) {
                    super.visitInsn(Opcodes.DUP);
                    super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Hud", "renderLive", "(Ljava/lang/Object;)V", false);
                    System.out.println("[Orbit] live HUD parts go under Gnetum's layer");
                }
                super.visitMethodInsn(op, owner, to, d, itf);
            }
        };
    }
    public static void premain(String args, Instrumentation inst) {
        Standby.listen();
        Warm.inst = inst;   // warm start records/preloads Knot classes (Warm)
        final boolean meter = !"off".equals(System.getProperty("orbit.meter"));
        Good.boot();   // a settings restore asked for with ".orbit restore <date>", before anything reads the files
        Perf.loadBoot();
        { Thread t = new Thread(() -> { try { Ranked.sr(); } catch (Throwable ignored) {} }, "Orbit ranked load"); t.setDaemon(true); t.start(); }   // the file is read before anything draws an SR (88+ ms on the render thread otherwise)
        Perf.applyModConfigs();
        Clip.keepRecorder();   // Orbit Clips: start the recorder helper if no Orbit runs one (e.g. Orbit closed after launch)
        final boolean splashLook = Perf.boot("menu", "splash", true);
        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> redefined,
                                    ProtectionDomain domain, byte[] bytes) {
                Boot.seen(loader, name);
                if (InvFix.ON && (InvFix.LORE.equals(name) || InvFix.MENU.equals(name))) try { return InvFix.LORE.equals(name) ? InvFix.lore(bytes) : InvFix.menu(bytes); } catch (Throwable t) { System.out.println("[Orbit] inventory fix off: " + t); return null; }
                if (InvFix.BUFFER.equals(name)) try { return InvFix.projectiles(bytes); } catch (Throwable t) { System.out.println("[Orbit] projectile fix off: " + t); return null; }
                if (Boot.MAIN.equals(name)) try { return Boot.patch(bytes); } catch (Throwable t) { System.out.println("[Orbit] fast start: main left alone: " + t); return null; }
                if (Standby.ON && Standby.MUSIC.equals(name)) try { return Standby.quiet(bytes); } catch (Throwable t) { return null; }
                if (Names.RENDERER.equals(name)) try { return Names.patch(bytes); } catch (Throwable t) { System.out.println("[Orbit] names: left alone: " + t); return null; }
                if (Sky.MANAGER.equals(name)) try { return Sky.patch(bytes); } catch (Throwable t) { System.out.println("[Orbit] fast skies off: " + t); return null; }
                if (Worlds.SCREEN.equals(name) || Worlds.TRACKER.equals(name) || Worlds.SERVER.equals(name)) try { return Worlds.TRACKER.equals(name) ? Worlds.noDelay(bytes) : Worlds.SERVER.equals(name) ? Worlds.ticks(bytes) : Worlds.patch(bytes); } catch (Throwable t) { System.out.println("[Orbit] fast worlds off: " + t); return null; }
                if (SoundFix.ENGINE.equals(name)) try { return SoundFix.patch(bytes); } catch (Throwable t) { System.out.println("[Orbit] sound fix off: " + t); return null; }
                if (Fences.ON && Fences.RING.equals(name)) try { return Fences.patch(bytes); } catch (Throwable t) { System.out.println("[Orbit] shared fences off: " + t); return null; }
                if (Shave.ON && Shave.wants(name)) try { return Shave.patch(loader, name, bytes); } catch (Throwable t) { System.out.println("[Orbit] shave off for " + name + ": " + t); return null; }
                final boolean glfw = meter && "org/lwjgl/glfw/GLFW".equals(name);
                final boolean gl = meter && "org/lwjgl/opengl/GL32C".equals(name);   // fence waits (Exp present split)
                final boolean render = "com/mojang/blaze3d/systems/RenderSystem".equals(name);
                final boolean splash = SPLASH.equals(name), limiter = FPS_LIMITER.equals(name);
                final boolean levelLoad = splashLook && "net/minecraft/class_3928".equals(name);   // LevelLoadingScreen
                final boolean connectS = splashLook && "net/minecraft/class_412".equals(name);     // ConnectScreen
                final boolean messageS = splashLook && "net/minecraft/class_424".equals(name);     // MessageScreen
                final boolean hitboxR = "net/minecraft/class_12155".equals(name);   // the F3+B hitbox debug renderer
                final boolean cubeMap = splashLook && "net/minecraft/class_751".equals(name);   // CubeMapRenderer: the menu panorama (join fly-in)
                final boolean saves = LEVEL_STORAGE.equals(name);
                final boolean widget = CLICKABLE_WIDGET.equals(name);
                final boolean hud = IN_GAME_HUD.equals(name), mouse = MOUSE.equals(name), keyboard = KEYBOARD.equals(name);
                final boolean skins = SKIN_DOWNLOADER.equals(name), tab = PLAYER_LIST_ENTRY.equals(name);
                final boolean ticks = MINECRAFT_CLIENT.equals(name), attacks = INTERACTION_MANAGER.equals(name), net = NET_HANDLER.equals(name);
                final boolean conn = CONNECTION.equals(name);
                final boolean shoulder = SHOULDER.equals(name), living = LIVING_RENDERER.equals(name), capeFeature = CAPE_FEATURE.equals(name), playerModel = PLAYER_MODEL.equals(name), held = HELD_ITEM.equals(name), nametag = PLAYER_RENDERER.equals(name), elytra = ELYTRA_FEATURE.equals(name), tabHud = PLAYER_LIST_HUD.equals(name), chatHud = CHAT_HUD.equals(name), msgHandler = MESSAGE_HANDLER.equals(name);
                final boolean screen = SCREEN.equals(name);
                final boolean entityRm = "net/minecraft/class_898".equals(name);   // EntityRenderManager.shouldRender: lobby player hiding (Director)
                final boolean overlay = OVERLAY.equals(name), ctxBar = CONTEXT_BAR.equals(name);
                final boolean worldR = "net/minecraft/class_761".equals(name), stack = "net/minecraft/class_1799".equals(name), boss = "net/minecraft/class_337".equals(name), chatScreen = "net/minecraft/class_408".equals(name), itemR = "net/minecraft/class_916".equals(name), drawCtx = "net/minecraft/class_332".equals(name), label = "net/minecraft/class_11689$class_12050".equals(name);
                if (!entityRm && !label && !drawCtx && !itemR && !worldR && !stack && !boss && !chatScreen && !overlay && !ctxBar && !splash && !levelLoad && !connectS && !messageS && !hitboxR && !cubeMap && !limiter && !screen && !glfw && !gl && !render && !saves && !widget && !hud && !mouse && !keyboard && !skins && !tab && !ticks && !attacks && !net && !conn && !shoulder && !living && !capeFeature && !playerModel && !held && !nametag && !elytra && !tabHud && !chatHud && !msgHandler) return null;
                try {
                    ClassReader reader = new ClassReader(bytes);
                    ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
                    reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
                        @Override
                        public MethodVisitor visitMethod(int access, String method, String desc,
                                                         String signature, String[] exceptions) {
                            MethodVisitor mv = super.visitMethod(access, method, desc, signature, exceptions);
                            // Exp: present split (swap, fence waits) and borderless fullscreen
                            if (glfw && "glfwSwapBuffers".equals(method) && "(J)V".equals(desc) || gl && ("glClientWaitSync".equals(method) && "(JIJ)I".equals(desc) || "glWaitSync".equals(method) && "(JIJ)V".equals(desc))) {
                                final String in = glfw ? "swapIn" : "fenceIn", out = glfw ? "swapOut" : "fenceOut";
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override protected void onMethodEnter() { mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Exp", in, "()V", false); }
                                    @Override protected void onMethodExit(int opcode) { if (opcode != ATHROW) mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Exp", out, "()V", false); }
                                };
                            }
                            if (glfw && "glfwSetWindowMonitor".equals(method) && "(JJIIIII)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        mv.visitVarInsn(LLOAD, 0); mv.visitVarInsn(LLOAD, 2);
                                        for (int s = 4; s <= 8; s++) mv.visitVarInsn(ILOAD, s);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Exp", "setMonitor", "(JJIIIII)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go); mv.visitInsn(RETURN); mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 7, new Object[] { Opcodes.LONG, Opcodes.LONG, Opcodes.INTEGER, Opcodes.INTEGER, Opcodes.INTEGER, Opcodes.INTEGER, Opcodes.INTEGER }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (glfw && Standby.ON && "glfwCreateWindow".equals(method) && desc.endsWith("JJ)J")) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override protected void onMethodEnter() {   // if (Standby.hidden()) glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Standby", "hidden", "()Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go);
                                        mv.visitLdcInsn(0x00020004); mv.visitInsn(ICONST_0);
                                        mv.visitMethodInsn(INVOKESTATIC, "org/lwjgl/glfw/GLFW", "glfwWindowHint", "(II)V", false);
                                        mv.visitLabel(go);
                                        Object text = desc.contains("CharSequence") ? "java/lang/CharSequence" : "java/nio/ByteBuffer";
                                        mv.visitFrame(Opcodes.F_NEW, 5, new Object[] { Opcodes.INTEGER, Opcodes.INTEGER, text, Opcodes.LONG, Opcodes.LONG }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (glfw && "glfwPollEvents".equals(method) && "()V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Meter", "enter", "()V", false);
                                    }

                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Meter", "exit", "()V", false);
                                    }
                                };
                            }
                            if (render && "limitDisplayFPS".equals(method) && "(I)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // if (Perf.limit(fps)) return;
                                        mv.visitVarInsn(ILOAD, 0);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Perf", "limit", "(I)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go);
                                        mv.visitInsn(RETURN);
                                        mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 1, new Object[] { Opcodes.INTEGER }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (limiter && LIMITER_UPDATE.equals(method) && "()I".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode == IRETURN) mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Perf", "fps", "(I)I", false);
                                    }
                                };
                            }
                            if (ticks && SET_SCREEN.equals(method) && "(Lnet/minecraft/class_437;)V".equals(desc)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {
                                        super.visitCode();
                                        // screen = (Screen) TitleMenu.swap(screen);
                                        super.visitVarInsn(Opcodes.ALOAD, 1);
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/TitleMenu", "swap", "(Ljava/lang/Object;)Ljava/lang/Object;", false);
                                        super.visitTypeInsn(Opcodes.CHECKCAST, "net/minecraft/class_437");
                                        super.visitVarInsn(Opcodes.ASTORE, 1);
                                    }
                                    // Again right before currentScreen = screen: mods such as Force Close Loading Screen
                                    // swap a TitleScreen for their own subclass after our check above.
                                    @Override
                                    public void visitFieldInsn(int op, String owner, String name, String fdesc) {
                                        if (op == Opcodes.PUTFIELD && "field_1755".equals(name)) {
                                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/TitleMenu", "swap", "(Ljava/lang/Object;)Ljava/lang/Object;", false);
                                            super.visitTypeInsn(Opcodes.CHECKCAST, "net/minecraft/class_437");
                                            super.visitInsn(Opcodes.DUP);
                                            super.visitVarInsn(Opcodes.ASTORE, 1);
                                        }
                                        super.visitFieldInsn(op, owner, name, fdesc);
                                    }
                                };
                            }
                            if (cubeMap && "method_3156".equals(method) && "(Lnet/minecraft/class_310;FF)V".equals(desc)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {   // the camera's pitch and yaw go through TitleMenu (Play flies the camera up into the sky)
                                        super.visitCode();
                                        super.visitVarInsn(Opcodes.FLOAD, 2);
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/TitleMenu", "panoPitch", "(F)F", false);
                                        super.visitVarInsn(Opcodes.FSTORE, 2);
                                        super.visitVarInsn(Opcodes.FLOAD, 3);
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/TitleMenu", "panoYaw", "(F)F", false);
                                        super.visitVarInsn(Opcodes.FSTORE, 3);
                                    }
                                    @Override
                                    public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                                        if ("net/minecraft/class_11279".equals(owner) && "method_71095".equals(m) && "(IIF)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;".equals(d))
                                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/TitleMenu", "panoFov", "(F)F", false);   // and its field of view narrows: a dolly in
                                        super.visitMethodInsn(op, owner, m, d, itf);
                                    }
                                };
                            }
                            if (hitboxR && "method_75432".equals(method) && "(Lnet/minecraft/class_1297;FZ)V".equals(desc)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {   // Fx.hitboxFor(entity): false skips this entity's box
                                        super.visitCode();
                                        Label draw = new Label();
                                        super.visitVarInsn(Opcodes.ALOAD, 1);
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Fx", "hitboxFor", "(Ljava/lang/Object;)Z", false);
                                        super.visitJumpInsn(Opcodes.IFNE, draw);
                                        super.visitInsn(Opcodes.RETURN);
                                        super.visitLabel(draw);
                                        super.visitFrame(Opcodes.F_NEW, 4, new Object[] { "net/minecraft/class_12155", "net/minecraft/class_1297", Opcodes.FLOAT, Opcodes.INTEGER }, 0, new Object[0]);
                                    }
                                };
                            }
                            if ((levelLoad || connectS) && SCREEN_RENDER.equals(method) && "(Lnet/minecraft/class_332;IIF)V".equals(desc)) {
                                final String owner = levelLoad ? "net/minecraft/class_3928" : "net/minecraft/class_412", hook = levelLoad ? "level" : "connect";
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {   // Orbit's join card (Join); false = Minecraft's own
                                        Label own = new Label();
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ILOAD, 2);
                                        mv.visitVarInsn(ILOAD, 3);
                                        mv.visitVarInsn(FLOAD, 4);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Join", hook, "(Ljava/lang/Object;Ljava/lang/Object;IIF)Z", false);
                                        mv.visitJumpInsn(IFEQ, own);
                                        mv.visitInsn(RETURN);
                                        mv.visitLabel(own);
                                        mv.visitFrame(Opcodes.F_NEW, 5, new Object[] { owner, "net/minecraft/class_332", Opcodes.INTEGER, Opcodes.INTEGER, Opcodes.FLOAT }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (messageS && "method_25420".equals(method) && "(Lnet/minecraft/class_332;IIF)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ILOAD, 2);
                                        mv.visitVarInsn(ILOAD, 3);
                                        mv.visitVarInsn(FLOAD, 4);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Join", "message", "(Ljava/lang/Object;Ljava/lang/Object;IIF)Z", false);
                                        mv.visitInsn(POP);
                                    }
                                };
                            }
                            if (splash && SCREEN_RENDER.equals(method) && "(Lnet/minecraft/class_332;IIF)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Splash", "enter", "(Ljava/lang/Object;)V", false);
                                    }
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Splash", "draw", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                    @Override
                                    public void visitMethodInsn(int op, String owner, String n, String d, boolean itf) {
                                        if (splashLook && "net/minecraft/class_332".equals(owner) && "method_25293".equals(n)) {   // the Mojang logo halves
                                            super.visitMethodInsn(INVOKESTATIC, "orbit/agent/Splash", "logo", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;IIFFIIIIIII)V", false);
                                            return;
                                        }
                                        if (splashLook && SPLASH.equals(owner) && "method_18103".equals(n)) {   // renderProgressBar
                                            super.visitMethodInsn(INVOKESTATIC, "orbit/agent/Splash", "bar", "(Ljava/lang/Object;Ljava/lang/Object;IIIIF)V", false);
                                            return;
                                        }
                                        super.visitMethodInsn(op, owner, n, d, itf);
                                        if (splashLook && "java/util/function/IntSupplier".equals(owner) && "getAsInt".equals(n))   // BRAND_ARGB: Orbit's background
                                            super.visitMethodInsn(INVOKESTATIC, "orbit/agent/Splash", "bg", "(I)I", false);
                                    }
                                };
                            }
                            if (meter && render && "flipFrame".equals(method)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Meter", "frame", "()V", false);
                                    }
                                    @Override
                                    protected void onMethodExit(int opcode) {   // flipFrame = buffer swap + event poll: its length is the present time
                                        if (opcode != ATHROW) mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Meter", "flipped", "()V", false);
                                    }
                                };
                            }
                            // LevelStorage(Path saves, Path backups, ...): swap both before anything
                            // reads them. Storing into argument slots ahead of super() is legal.
                            if (saves && "<init>".equals(method) && desc.startsWith("(Ljava/nio/file/Path;Ljava/nio/file/Path;")) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {
                                        super.visitCode();
                                        for (int slot = 1; slot <= 2; slot++) {
                                            super.visitVarInsn(Opcodes.ALOAD, slot);
                                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Dirs", "real",
                                                    "(Ljava/nio/file/Path;)Ljava/nio/file/Path;", false);
                                            super.visitVarInsn(Opcodes.ASTORE, slot);
                                        }
                                    }
                                };
                            }
                            if (hud && method.contains("gnetum$wrapHudRender")) return layerHook(mv);
                            if (hud && "method_1753".equals(method) && desc.startsWith("(Lnet/minecraft/class_332;")) {   // Gui.render, Gnetum's wrapping included
                                return new AdviceAdapter(Opcodes.ASM9, layerHook(mv), access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode == RETURN) {
                                            mv.visitVarInsn(ALOAD, 1);
                                            mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Hud", "renderLive", "(Ljava/lang/Object;)V", false);
                                        }
                                    }
                                };
                            }
                            if (hud && RENDER_MAIN_HUD.equals(method) && desc.startsWith("(Lnet/minecraft/class_332;")) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode == RETURN) {
                                            mv.visitVarInsn(ALOAD, 1);
                                            mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Hud", "render", "(Ljava/lang/Object;)V", false);
                                        }
                                    }
                                };
                            }
                            if (mouse && ON_MOUSE_BUTTON.equals(method) && "(JLnet/minecraft/class_11910;I)V".equals(desc)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {
                                        super.visitCode();
                                        super.visitVarInsn(Opcodes.ALOAD, 3);   // the long window takes slots 1-2
                                        super.visitVarInsn(Opcodes.ILOAD, 4);
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Hud", "click", "(Ljava/lang/Object;I)V", false);
                                    }
                                };
                            }
                            if (entityRm && "method_3950".equals(method) && "(Lnet/minecraft/class_1297;Lnet/minecraft/class_4604;DDD)Z".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // if (Director.hide(entity)) return false;   (render only: the entity, its hitbox and its updates stay)
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Director", "hide", "(Ljava/lang/Object;)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go);
                                        mv.visitInsn(ICONST_0);
                                        mv.visitInsn(IRETURN);
                                        mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 6, new Object[] { "net/minecraft/class_898", "net/minecraft/class_1297", "net/minecraft/class_4604", Opcodes.DOUBLE, Opcodes.DOUBLE, Opcodes.DOUBLE }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (shoulder && SHOULDER_RENDER.equals(method) && "(Lnet/minecraft/class_4587;Lnet/minecraft/class_11659;ILnet/minecraft/class_10055;FF)V".equals(desc)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {
                                        super.visitCode();
                                        super.visitVarInsn(Opcodes.ALOAD, 1);
                                        super.visitVarInsn(Opcodes.ALOAD, 2);
                                        super.visitVarInsn(Opcodes.ILOAD, 3);
                                        super.visitVarInsn(Opcodes.ALOAD, 4);
                                        super.visitVarInsn(Opcodes.FLOAD, 5);
                                        super.visitVarInsn(Opcodes.FLOAD, 6);
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Pets", "shoulder", "(Ljava/lang/Object;Ljava/lang/Object;ILjava/lang/Object;FF)V", false);
                                    }
                                };
                            }
                            if (capeFeature && CAPE_RENDER.equals(method) && "(Lnet/minecraft/class_4587;Lnet/minecraft/class_11659;ILnet/minecraft/class_10055;FF)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // if (Cloth.render(matrices, queue, light, state)) return;
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ALOAD, 2);
                                        mv.visitVarInsn(ILOAD, 3);
                                        mv.visitVarInsn(ALOAD, 4);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Cloth", "render", "(Ljava/lang/Object;Ljava/lang/Object;ILjava/lang/Object;)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go);
                                        mv.visitInsn(RETURN);
                                        mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 7, new Object[] { CAPE_FEATURE, "net/minecraft/class_4587", "net/minecraft/class_11659", Opcodes.INTEGER, "net/minecraft/class_10055", Opcodes.FLOAT, Opcodes.FLOAT }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (held && "method_3217".equals(method) && "(Lnet/minecraft/class_4587;Lnet/minecraft/class_1306;F)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        mv.visitVarInsn(ALOAD, 1); mv.visitVarInsn(ALOAD, 2); mv.visitVarInsn(FLOAD, 3);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Slash", "swing", "(Ljava/lang/Object;Ljava/lang/Object;F)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go); mv.visitInsn(RETURN); mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 4, new Object[] { HELD_ITEM, "net/minecraft/class_4587", "net/minecraft/class_1306", Opcodes.FLOAT }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (held && "method_65816".equals(method) && "(FLnet/minecraft/class_4587;ILnet/minecraft/class_1306;)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        mv.visitVarInsn(FLOAD, 1); mv.visitVarInsn(ALOAD, 2); mv.visitVarInsn(ALOAD, 4);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Slash", "swingArm", "(FLjava/lang/Object;Ljava/lang/Object;)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go); mv.visitInsn(RETURN); mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 5, new Object[] { HELD_ITEM, Opcodes.FLOAT, "net/minecraft/class_4587", Opcodes.INTEGER, "net/minecraft/class_1306" }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (overlay && "method_70939".equals(method)) return new MethodVisitor(Opcodes.ASM9, mv) {   // the popped totem: its size
                                @Override public void visitLdcInsn(Object v) { if (v instanceof Float f && f == 0.8f) super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Fx", "pop", "()F", false); else super.visitLdcInsn(v); }
                            };
                            if (overlay && FIRE.equals(method) && "(Lnet/minecraft/class_4587;Lnet/minecraft/class_4597;Lnet/minecraft/class_1058;)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override protected void onMethodEnter() { mv.visitVarInsn(ALOAD, 0); mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Tweaks", "fireIn", "(Ljava/lang/Object;)V", false); }
                                    @Override protected void onMethodExit(int opcode) { mv.visitVarInsn(ALOAD, 0); mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Tweaks", "fireOut", "(Ljava/lang/Object;)V", false); }
                                };
                            }
                            if (held && "method_3233".equals(method) && "(Lnet/minecraft/class_1309;Lnet/minecraft/class_1799;Lnet/minecraft/class_811;Lnet/minecraft/class_4587;Lnet/minecraft/class_11659;I)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override protected void onMethodEnter() {
                                        mv.visitVarInsn(ALOAD, 2); mv.visitVarInsn(ALOAD, 3); mv.visitVarInsn(ALOAD, 4);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Tweaks", "heldIn", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                    @Override protected void onMethodExit(int opcode) { mv.visitVarInsn(ALOAD, 4); mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Tweaks", "heldOut", "(Ljava/lang/Object;)V", false); }
                                };
                            }
                            if (ctxBar && XP_TEXT.equals(method)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override public void visitLdcInsn(Object v) {
                                        if (Integer.valueOf(-8323296).equals(v)) super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Tweaks", "xpText", "()I", false);
                                        else super.visitLdcInsn(v);
                                    }
                                };
                            }
                            if (worldR && "method_22712".equals(method) && "(Lnet/minecraft/class_4587;Lnet/minecraft/class_4588;DDDLnet/minecraft/class_12074;IF)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // color = Fx.outlineColor(color); width = Fx.outlineWidth(width);   slots: color 10, width 11
                                        mv.visitVarInsn(ILOAD, 10);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "outlineColor", "(I)I", false);
                                        mv.visitVarInsn(ISTORE, 10);
                                        mv.visitVarInsn(FLOAD, 11);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "outlineWidth", "(F)F", false);
                                        mv.visitVarInsn(FSTORE, 11);
                                    }
                                };
                            }
                            if (label && "method_74829".equals(method)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitLdcInsn(Object v) {
                                        super.visitLdcInsn(v);
                                        if (Float.valueOf(0.25f).equals(v)) super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Fx", "tagBg", "(F)F", false);   // background opacity fallback
                                        else if (Float.valueOf(0.025f).equals(v) || Float.valueOf(-0.025f).equals(v)) super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Fx", "tagScale", "(F)F", false);
                                    }
                                };
                            }
                            if (drawCtx && "method_71273".equals(method) && "(Lnet/minecraft/class_327;Ljava/util/List;IILnet/minecraft/class_8000;Lnet/minecraft/class_2960;Z)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitVarInsn(ALOAD, 2);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "tipIn", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "tipOut", "(Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (itemR && "method_62470".equals(method) && "(Lnet/minecraft/class_1542;Lnet/minecraft/class_10039;F)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ALOAD, 2);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "itemState", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (itemR && "method_3996".equals(method) && "(Lnet/minecraft/class_10039;Lnet/minecraft/class_4587;Lnet/minecraft/class_11659;Lnet/minecraft/class_12075;)V".equals(desc)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    boolean done;
                                    @Override
                                    public void visitMethodInsn(int op, String owner, String n, String d, boolean itf) {
                                        super.visitMethodInsn(op, owner, n, d, itf);
                                        if (!done && "net/minecraft/class_4587".equals(owner) && "method_22907".equals(n)) {   // right after vanilla's spin
                                            done = true;
                                            super.visitVarInsn(Opcodes.ALOAD, 1);
                                            super.visitVarInsn(Opcodes.ALOAD, 2);
                                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Fx", "itemLay", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                        }
                                    }
                                };
                            }
                            if (stack && "method_7958".equals(method) && "()Z".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != IRETURN) return;
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitInsn(SWAP);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "glint", "(Ljava/lang/Object;Z)Z", false);
                                    }
                                };
                            }
                            final int hudK = boss && "method_1796".equals(method) && "(Lnet/minecraft/class_332;)V".equals(desc) ? 0
                                    : hud && "method_1757".equals(method) && "(Lnet/minecraft/class_332;Lnet/minecraft/class_266;)V".equals(desc) ? 1
                                    : hud && "method_55801".equals(method) && "(Lnet/minecraft/class_332;Lnet/minecraft/class_9779;)V".equals(desc) ? 2
                                    : tabHud && "method_1919".equals(method) && "(Lnet/minecraft/class_332;ILnet/minecraft/class_269;Lnet/minecraft/class_266;)V".equals(desc) ? 3 : -1;
                            if (hudK >= 0) {
                                final Object[] locals = hudK == 0 ? new Object[] { name, "net/minecraft/class_332" }
                                        : hudK == 1 ? new Object[] { name, "net/minecraft/class_332", "net/minecraft/class_266" }
                                        : hudK == 2 ? new Object[] { name, "net/minecraft/class_332", "net/minecraft/class_9779" }
                                        : new Object[] { name, "net/minecraft/class_332", Opcodes.INTEGER, "net/minecraft/class_269", "net/minecraft/class_266" };
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // if (!Fx.hudIn(k, ctx)) return;
                                        mv.visitLdcInsn(hudK);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "hudIn", "(ILjava/lang/Object;)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFNE, go);
                                        mv.visitInsn(RETURN);
                                        mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, locals.length, locals, 0, new Object[0]);
                                    }
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        mv.visitLdcInsn(hudK);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "hudOut", "(ILjava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (tabHud && "method_1923".equals(method) && "(Lnet/minecraft/class_332;IIILnet/minecraft/class_640;)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // if (Fx.tabPing(ctx, width, x, y, entry)) return;
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ILOAD, 2);
                                        mv.visitVarInsn(ILOAD, 3);
                                        mv.visitVarInsn(ILOAD, 4);
                                        mv.visitVarInsn(ALOAD, 5);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "tabPing", "(Ljava/lang/Object;IIILjava/lang/Object;)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go);
                                        mv.visitInsn(RETURN);
                                        mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 6, new Object[] { PLAYER_LIST_HUD, "net/minecraft/class_332", Opcodes.INTEGER, Opcodes.INTEGER, Opcodes.INTEGER, "net/minecraft/class_640" }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (chatScreen && "method_44056".equals(method) && "(Ljava/lang/String;Z)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // if (Fx.outgoing(text)) return;   .orbit commands stay on this PC
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "outgoing", "(Ljava/lang/String;)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go);
                                        mv.visitInsn(RETURN);
                                        mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 3, new Object[] { "net/minecraft/class_408", "java/lang/String", Opcodes.INTEGER }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (screen && SCREEN_RENDER.equals(method) && "(Lnet/minecraft/class_332;IIF)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        // Party.render(this, ctx);
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Party", "render", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (chatHud && CHAT_ADD.equals(method) && "(Lnet/minecraft/class_2561;Lnet/minecraft/class_7469;Lnet/minecraft/class_7591;)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // Troll.onChat(text, signature, indicator); text = Fx.chat(this, text);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ALOAD, 2);
                                        mv.visitVarInsn(ALOAD, 3);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Troll", "onChat", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "chat", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false);
                                        mv.visitTypeInsn(CHECKCAST, "net/minecraft/class_2561");
                                        mv.visitVarInsn(ASTORE, 1);
                                    }
                                };
                            }
                            if (msgHandler && ON_SIGNED_CHAT.equals(method) && "(Lnet/minecraft/class_7471;Lcom/mojang/authlib/GameProfile;Lnet/minecraft/class_2556$class_7602;)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // Troll.signed(message, params);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ALOAD, 3);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Troll", "signed", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (tabHud && TAB_NAME.equals(method) && "(Lnet/minecraft/class_640;)Lnet/minecraft/class_2561;".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != ARETURN) return;
                                        // return Ranked.tabName(entry, result);   the result is on the stack
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitInsn(SWAP);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Ranked", "tabName", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitInsn(SWAP);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fx", "tabName", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false);
                                        mv.visitTypeInsn(CHECKCAST, "net/minecraft/class_2561");
                                    }
                                };
                            }
                            if (elytra && ELYTRA_RENDER.equals(method) && "(Lnet/minecraft/class_4587;Lnet/minecraft/class_11659;ILnet/minecraft/class_10034;FF)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // if (Pets.hideElytra(state)) return;   slots: this 0, matrices 1, queue 2, light 3, state 4, yaw 5, pitch 6
                                        mv.visitVarInsn(ALOAD, 4);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Pets", "hideElytra", "(Ljava/lang/Object;)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go);
                                        mv.visitInsn(RETURN);
                                        mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 7, new Object[] { ELYTRA_FEATURE, "net/minecraft/class_4587", "net/minecraft/class_11659", Opcodes.INTEGER, "net/minecraft/class_10034", Opcodes.FLOAT, Opcodes.FLOAT }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (nametag && PLAYER_UPDATE_STATE.equals(method) && "(Lnet/minecraft/class_11890;Lnet/minecraft/class_10055;F)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ALOAD, 2);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Ranked", "label", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (playerModel && SET_ANGLES.equals(method) && "(Lnet/minecraft/class_10055;)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Pets", "pose", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (living && SETUP_TRANSFORMS.equals(method) && "(Lnet/minecraft/class_10042;Lnet/minecraft/class_4587;FF)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ALOAD, 2);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Pets", "transform", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (mouse && ON_SCROLL.equals(method) && "(JDD)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // if (Pets.scroll(vertical)) return;   slots: this 0, window 1-2, horizontal 3-4, vertical 5-6
                                        mv.visitVarInsn(DLOAD, 5);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Pets", "scroll", "(D)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go);
                                        mv.visitInsn(RETURN);
                                        mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 4, new Object[] { MOUSE, Opcodes.LONG, Opcodes.DOUBLE, Opcodes.DOUBLE }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (keyboard && ON_KEY.equals(method) && "(JILnet/minecraft/class_11908;)V".equals(desc)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {
                                        super.visitCode();
                                        super.visitVarInsn(Opcodes.ILOAD, 3);   // action (the long window takes slots 1-2)
                                        super.visitVarInsn(Opcodes.ALOAD, 4);   // KeyInput
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/HudEditor", "key", "(ILjava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (skins && REGISTER_SKIN.equals(method) && desc.startsWith("(Lnet/minecraft/class_12079$class_12081;Lnet/minecraft/class_1011;)")) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {
                                        super.visitCode();
                                        super.visitVarInsn(Opcodes.ALOAD, 1);   // the skin's texture asset
                                        super.visitVarInsn(Opcodes.ALOAD, 2);   // its pixels
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Capes", "seen", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            // getSkinTextures: return Capes.apply(this, result).
                            if (tab && GET_SKIN_TEXTURES.equals(method) && "()Lnet/minecraft/class_8685;".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != ARETURN) return;
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitInsn(SWAP);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Capes", "apply", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false);
                                        mv.visitTypeInsn(CHECKCAST, "net/minecraft/class_8685");
                                    }
                                };
                            }
                            if (ticks && CLIENT_TICK.equals(method) && "()V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode != RETURN) return;
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Fight", "tick", "(Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            if (attacks && ATTACK_ENTITY.equals(method) && "(Lnet/minecraft/class_1657;Lnet/minecraft/class_1297;)V".equals(desc)) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {
                                        super.visitCode();
                                        super.visitVarInsn(Opcodes.ALOAD, 1);
                                        super.visitVarInsn(Opcodes.ALOAD, 2);
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Fight", "attack", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            // onEntityVelocityUpdate, once it has run on the main thread (the first call, on the network
                            // thread, throws to hand itself over): the AI's jump reset reacts to its own knockback.
                            if (net && VELOCITY_UPDATE.equals(method) && "(Lnet/minecraft/class_2743;)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode == ATHROW) return;
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Ai", "knockback", "(Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            // onEntityStatus, the same way: a totem pop (status 35) re-totems the AI the moment the game
                            // hears of it, not at its next tick.
                            if (net && "method_11148".equals(method) && "(Lnet/minecraft/class_2663;)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodExit(int opcode) {
                                        if (opcode == ATHROW) return;
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/AiItems", "status", "(Ljava/lang/Object;)V", false);
                                    }
                                };
                            }
                            // drawTextWithMargin: text = Menu.label(text, this), before anything reads it.
                            if (conn && READ0.equals(method) && "(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/class_2596;)V".equals(desc)) {
                                return new AdviceAdapter(Opcodes.ASM9, mv, access, method, desc) {
                                    @Override
                                    protected void onMethodEnter() {
                                        // if (Lag.hold(this, ctx, packet)) return;
                                        mv.visitVarInsn(ALOAD, 0);
                                        mv.visitVarInsn(ALOAD, 1);
                                        mv.visitVarInsn(ALOAD, 2);
                                        mv.visitMethodInsn(INVOKESTATIC, "orbit/agent/Lag", "hold", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z", false);
                                        Label go = new Label();
                                        mv.visitJumpInsn(IFEQ, go);
                                        mv.visitInsn(RETURN);
                                        mv.visitLabel(go);
                                        mv.visitFrame(Opcodes.F_NEW, 3, new Object[] { CONNECTION, "io/netty/channel/ChannelHandlerContext", "net/minecraft/class_2596" }, 0, new Object[0]);
                                    }
                                };
                            }
                            if (widget && DRAW_LABEL.equals(method) && desc.startsWith("(Lnet/minecraft/class_12225;Lnet/minecraft/class_2561;")) {
                                return new MethodVisitor(Opcodes.ASM9, mv) {
                                    @Override
                                    public void visitCode() {
                                        super.visitCode();
                                        super.visitVarInsn(Opcodes.ALOAD, 2);
                                        super.visitVarInsn(Opcodes.ALOAD, 0);
                                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Menu", "label",
                                                "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false);
                                        super.visitTypeInsn(Opcodes.CHECKCAST, "net/minecraft/class_2561");
                                        super.visitVarInsn(Opcodes.ASTORE, 2);
                                    }
                                };
                            }
                            return mv;
                        }
                    }, ClassReader.EXPAND_FRAMES);   // AdviceAdapter needs expanded frames (Ixeris adds branches to GLFW)
                    System.out.println(label ? "[Orbit] nametag style hooked into labels" : drawCtx ? "[Orbit] scrollable tooltips hooked into DrawContext" : itemR ? "[Orbit] item physics hooked into ItemEntityRenderer" : worldR ? "[Orbit] block outline hooked into WorldRenderer" : stack ? "[Orbit] shiny pots hooked into ItemStack" : boss ? "[Orbit] boss bar editor hooked" : chatScreen ? "[Orbit] .orbit commands hooked into ChatScreen" : hitboxR ? "[Orbit] hitbox filter hooked" : cubeMap ? "[Orbit] panorama fly-in hooked" : levelLoad || connectS || messageS ? "[Orbit] join card hooked into " + name : splash ? "[Orbit] loading screen hooked into SplashOverlay" + (splashLook ? "" : " (Minecraft's look)")
                            : limiter ? "[Orbit] FPS caps hooked into InactivityFpsLimiter"
                            : render ? "[Orbit] frame meter / precise limiter hooked into RenderSystem"
                            : saves ? "[Orbit] world folders: junction-safe paths enabled"
                            : widget ? "[Orbit] menu theme hooked into widget labels"
                            : hud ? "[Orbit] HUD hooked into InGameHud"
                            : mouse ? "[Orbit] click counter hooked into Mouse"
                            : keyboard ? "[Orbit] HUD editor key hooked into Keyboard"
                            : skins ? "[Orbit] capes: reading skin markers"
                            : tab ? "[Orbit] capes hooked into PlayerListEntry"
                            : ticks ? "[Orbit] fight recorder + title menu hooked into MinecraftClient"
                            : attacks ? "[Orbit] fight recorder hooked into attacks"
                            : net ? "[Orbit] AI jump reset hooked into knockback"
                            : conn ? "[Orbit] singleplayer ping simulator hooked into ClientConnection"
                            : shoulder ? "[Orbit] bunny hooked into ShoulderParrotFeatureRenderer"
                            : living ? "[Orbit] emotes hooked into LivingEntityRenderer"
                            : capeFeature ? "[Orbit] live capes hooked into CapeFeatureRenderer"
                            : playerModel ? "[Orbit] emote poses hooked into PlayerEntityModel"
                            : held ? "[Orbit] karambit slash hooked into HeldItemRenderer"
                            : nametag ? "[Orbit] ranked name tags hooked into PlayerEntityRenderer"
                            : elytra ? "[Orbit] wings hooked into ElytraFeatureRenderer"
                            : tabHud ? "[Orbit] Orbit marks hooked into the tab list"
                            : chatHud ? "[Orbit] troll week hooked into chat"
                            : msgHandler ? "[Orbit] troll week hooked into signed chat"
                            : screen ? "[Orbit] party lineup hooked into Screen.render"
                            : gl ? "[Orbit] fence timer hooked into GL32C"
                            : "[Orbit] stutter meter attached to " + (glfw ? "glfwPollEvents" : "RenderSystem.flipFrame"));
                    return writer.toByteArray();
                } catch (Throwable t) {
                    System.out.println("[Orbit] agent failed on " + name + ": " + t);
                    return null;
                }
            }
        });
        if (Ab.RUN || Ab.TIMED) inst.addTransformer(new ClassFileTransformer() {   // bench only, after the hooks above
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
                if (Ab.wants(name)) try { return Ab.TIMED ? Ab.time(name, bytes) : Ab.skip(bytes); } catch (Throwable t) { System.out.println("[Orbit] AB: " + t); }
                return null;
            }
        });
    }
}
