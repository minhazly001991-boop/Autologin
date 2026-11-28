package com.autologin;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class AutoLogin implements ClientModInitializer {
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
            .getConfigDir().resolve("autologin.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Cấu hình lưu trong config/autologin.json */
    static class Config {
        // Khóa: địa chỉ server (hoặc "*" cho mọi server). Giá trị: mật khẩu.
        Map<String, String> passwords = new HashMap<>();
        boolean autoReconnect = true;
        int reconnectDelaySeconds = 10;
        int maxReconnectAttempts = 5;
    }

    private static Config config = new Config();

    // --- trạng thái auto login ---
    private static String pendingPassword;
    private static int loginTicks;

    // --- trạng thái auto reconnect ---
    private static ServerData target;   // server gần nhất đã vào thành công
    private static int attempts;        // số lần đã thử kết nối lại
    private static int waitTicks = -1;  // đếm ngược tới lần thử tiếp theo (-1 = chưa đếm)

    @Override
    public void onInitializeClient() {
        loadConfig();

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            ServerData server = client.getCurrentServer();
            if (server == null) { // chơi đơn
                target = null;
                return;
            }
            target = server;
            attempts = 0;
            waitTicks = -1;

            String pw = findPassword(server.ip);
            if (pw != null) {
                pendingPassword = pw;
                loginTicks = 40; // chờ ~2 giây cho server gửi yêu cầu đăng nhập
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            tickLogin(client);
            tickReconnect(client);
        });
    }

    private static void tickLogin(Minecraft client) {
        if (pendingPassword == null || client.player == null) return;
        if (--loginTicks <= 0) {
            client.player.connection.sendCommand("login " + pendingPassword);
            pendingPassword = null;
        }
    }

    private static void tickReconnect(Minecraft client) {
        if (!config.autoReconnect || target == null || client.level != null) return;

        Screen screen = client.screen;

        if (screen instanceof DisconnectedScreen) {
            // Bị kick / mất kết nối / kết nối thất bại
            if (waitTicks < 0) {
                if (attempts >= config.maxReconnectAttempts) {
                    target = null; // hết số lần thử
                    return;
                }
                waitTicks = Math.max(0, config.reconnectDelaySeconds) * 20;
            } else if (--waitTicks <= 0) {
                waitTicks = -1;
                attempts++;
                reconnect(client);
            }
        } else if (screen instanceof TitleScreen || screen instanceof JoinMultiplayerScreen) {
            // Người chơi tự thoát ra menu => không kết nối lại
            target = null;
            waitTicks = -1;
        }
    }

    private static void reconnect(Minecraft client) {
        try {
            ServerAddress address = ServerAddress.parseString(target.ip);
            Screen parent = new JoinMultiplayerScreen(new TitleScreen());
            ConnectScreen.startConnecting(parent, client, address, target, false, null);
        } catch (Exception e) {
            e.printStackTrace();
            target = null;
        }
    }

    private static String findPassword(String address) {
        String wanted = address.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> e : config.passwords.entrySet()) {
            if (e.getKey().toLowerCase(Locale.ROOT).equals(wanted)) return e.getValue();
        }
        return config.passwords.get("*");
    }

    private static void loadConfig() {
        try {
            if (!Files.exists(CONFIG_PATH)) {
                config.passwords.put("play.example.com", "matkhau_cua_ban");
                saveConfig();
                return;
            }
            JsonObject root = GSON.fromJson(Files.readString(CONFIG_PATH), JsonObject.class);
            if (root == null) return;

            if (root.has("passwords") || root.has("autoReconnect")) {
                config = GSON.fromJson(root, Config.class);
            } else {
                // Định dạng cũ (bản 1.0): cả file là map địa chỉ -> mật khẩu
                config = new Config();
                for (Map.Entry<String, JsonElement> e : root.entrySet()) {
                    config.passwords.put(e.getKey(), e.getValue().getAsString());
                }
            }
            if (config.passwords == null) config.passwords = new HashMap<>();
            saveConfig(); // ghi lại để bổ sung các mục còn thiếu
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void saveConfig() throws Exception {
        Files.writeString(CONFIG_PATH, GSON.toJson(config));
    }
}
