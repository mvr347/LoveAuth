package me.lovelace.loveAuth.premium;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelPipeline;
import me.lovelace.loveAuth.LoveAuth;
import org.bukkit.Bukkit;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hooks into the server's Netty accept pipeline so that {@link LoginInterceptHandler}
 * can run a real Mojang authentication handshake per-connection, even though
 * the server itself runs with online-mode=false. Entirely opt-in and best-effort:
 * any setup failure leaves {@link #isActive()} false and changes nothing about
 * normal (offline) login behaviour.
 */
public final class PremiumVerificationManager {
    private final LoveAuth plugin;
    private static final String ACCEPT_HOOK_NAME = "loveauth_accept_intercept";

    private final MojangSessionClient sessionClient = new MojangSessionClient();
    private final List<Channel> hookedParents = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile NmsHandles handles;
    private volatile boolean active;

    public PremiumVerificationManager(LoveAuth plugin) {
        this.plugin = plugin;
    }

    public boolean isActive() {
        return active;
    }

    /**
     * Whether {@code username} is already registered locally under a genuine
     * licensed (premium, v4-UUID) account. Unregistered names are never
     * blocked - the very first join under a name decides whether that name
     * becomes a premium or a cracked account, and this check is what lets a
     * later cracked client get rejected from squatting an already-claimed
     * premium name. Mojang license status alone (whether the name happens to
     * exist on Mojang) is irrelevant here.
     */
    public java.util.concurrent.CompletableFuture<Boolean> isRegisteredPremiumName(String username) {
        return plugin.getDatabaseManager().findPlayerByName(username)
                .thenApply(record -> record.isPresent() && record.get().uuid().version() == 4);
    }

    public long getTimeoutMs() {
        return plugin.getConfigManager().getPremiumVerificationTimeoutMs();
    }

    LoveAuth getPlugin() {
        return plugin;
    }

    NmsHandles getHandles() {
        return handles;
    }

    MojangSessionClient getSessionClient() {
        return sessionClient;
    }

    public void initialize() {
        if (!plugin.getConfigManager().isPremiumVerificationEnabled()) return;
        try {
            Object craftServer = Bukkit.getServer();
            Object minecraftServer = craftServer.getClass().getMethod("getServer").invoke(craftServer);
            handles = new NmsHandles(minecraftServer);

            Object connectionListener = minecraftServer.getClass().getMethod("getConnection").invoke(minecraftServer);
            Field channelsField = findField(connectionListener.getClass(), "channels");
            channelsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<ChannelFuture> channels = (List<ChannelFuture>) channelsField.get(connectionListener);

            int installed = 0;
            for (ChannelFuture future : channels) {
                installAcceptHook(future.channel());
                installed++;
            }
            if (installed == 0) {
                throw new IllegalStateException("no bound listening channels found");
            }

            active = true;
            plugin.getLogManager().infoKey("log.premium-verify-enabled", Map.of("count", String.valueOf(installed)));
        } catch (Throwable t) {
            active = false;
            handles = null;
            if (isUnsupportedCore(t)) {
                // The core has no vanilla/Paper network internals (Soulshale runs the socket in Rust): not a bug of ours.
                plugin.getLogManager().warnKey("log.premium-verify-unsupported", Map.of("message", String.valueOf(t.getMessage())));
            } else {
                plugin.getLogManager().errorKey("log.premium-verify-setup-failed", Map.of("message", String.valueOf(t.getMessage())), t);
            }
        }
    }

    /**
     * True when setup failed only because the server core lacks the NMS classes, methods or netty channels the check
     * hooks into. Such a failure is expected on non-Paper cores and must not look like a crash in the log.
     */
    static boolean isUnsupportedCore(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof ReflectiveOperationException || c instanceof LinkageError) return true;
            if (c instanceof IllegalStateException && String.valueOf(c.getMessage()).startsWith("no bound listening channels")) return true;
            if (c.getCause() == c) break;
        }
        return false;
    }

    private static Field findField(Class<?> clazz, String name) throws NoSuchFieldException {
        for (Class<?> c = clazz; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // try the superclass
            }
        }
        throw new NoSuchFieldException(name);
    }

    /**
     * Removes the Netty accept hooks installed by {@link #initialize()} so that no
     * pipeline keeps a reference into this plugin's classloader after disable. Without
     * this, a new connection arriving after the plugin jar is closed (e.g. on /reload)
     * would fail to load the handler classes with "zip file closed".
     */
    public synchronized void shutdown() {
        active = false;
        for (Channel parent : hookedParents) {
            try {
                parent.eventLoop().execute(() -> {
                    if (parent.pipeline().get(ACCEPT_HOOK_NAME) != null) {
                        parent.pipeline().remove(ACCEPT_HOOK_NAME);
                    }
                });
            } catch (Throwable t) {
                // Channel already closing/closed is expected here on plugin disable; log at
                // FINE so genuine problems are still traceable without spamming console on reload.
                plugin.getLogger().log(java.util.logging.Level.FINE,
                        "Failed to remove accept hook (channel likely already closing)", t);
            }
        }
        hookedParents.clear();
        handles = null;
        sessionClient.close();
    }

    private void installAcceptHook(Channel parentChannel) {
        parentChannel.pipeline().addFirst(ACCEPT_HOOK_NAME,
                new AcceptedChannelHook(this::isActive, this::attachLoginIntercept));
        hookedParents.add(parentChannel);
    }

    private synchronized void attachLoginIntercept(Channel child) {
        NmsHandles snapshot = handles;
        if (!active || snapshot == null || !child.isOpen() || !child.isRegistered()) return;
        try {
            ChannelPipeline pipeline = child.pipeline();
            String anchor = findConnectionHandlerName(pipeline, snapshot);
            if (anchor == null || pipeline.get("loveauth_login_intercept") != null) return;
            pipeline.addBefore(anchor, "loveauth_login_intercept", new LoginInterceptHandler(this, anchor));
        } catch (Exception e) {
            plugin.getLogManager().errorKey("log.premium-verify-error",
                    Map.of("player", "?", "message", String.valueOf(e.getMessage())), e);
        }
    }

    private String findConnectionHandlerName(ChannelPipeline pipeline, NmsHandles snapshot) {
        if (pipeline.get("packet_handler") != null) return "packet_handler";
        for (Map.Entry<String, ChannelHandler> entry : pipeline.toMap().entrySet()) {
            if (snapshot.connectionClass.isInstance(entry.getValue())) return entry.getKey();
        }
        return null;
    }

    /**
     * Takes {@code handles} as a parameter rather than reading the {@link #handles} field
     * directly - the caller (LoginInterceptHandler) captured its own NmsHandles snapshot at
     * the start of this connection and threads it through the whole handshake specifically so
     * it stays valid even if the field gets nulled out by {@link #shutdown()} mid-handshake
     * (e.g. a plugin disable/reload racing an in-flight Mojang session-server round trip).
     * Reading the field here instead would reintroduce exactly that race as a NullPointerException.
     */
    Object buildVerifiedProfile(NmsHandles handles, UUID id, String name, List<MojangSessionClient.TextureProperty> properties) throws ReflectiveOperationException {
        if (properties.isEmpty()) {
            return handles.gameProfileCtor2.newInstance(id, name);
        }
        Object multimap = handles.multimapCreate.invoke(null);
        for (MojangSessionClient.TextureProperty property : properties) {
            Object propertyObj = handles.propertyCtor3.newInstance(property.name(), property.value(), property.signature());
            handles.multimapPut.invoke(multimap, property.name(), propertyObj);
        }
        Object propertyMap = handles.propertyMapCtor.newInstance(multimap);
        return handles.gameProfileCtor3.newInstance(id, name, propertyMap);
    }

    void logHandshakeError(String username, Throwable error) {
        plugin.getLogManager().errorKey("log.premium-verify-error",
                Map.of("player", username, "message", String.valueOf(error.getMessage())), error);
    }

    void logPremiumNameBlocked(String username) {
        plugin.getLogManager().infoKey("log.premium-name-blocked", Map.of("player", username));
    }

    String getPremiumNameTakenMessage() {
        return plugin.getLangManager().plain("block.premium-name-taken");
    }
}
