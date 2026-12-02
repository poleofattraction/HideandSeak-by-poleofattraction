package ua.sunflower.hideandseek.snapshot;

import ua.sunflower.hideandseek.SunflowerHideAndSeek;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Файлове сховище знімків стану гравців (щоб після краху сервера чи виходу під час гри
 * можна було повернути інвентар). Уся робота з диском іде в окремому потоці.
 */
public final class SnapshotStore {

    private final SunflowerHideAndSeek plugin;
    private final File dir;
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HideAndSeek-Snapshots");
        t.setDaemon(true);
        return t;
    });

    public SnapshotStore(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "snapshots");
        // одноразове читання списку під час старту плагіна
        File[] files = dir.listFiles((d, name) -> name.endsWith(".yml"));
        if (files != null) {
            for (File f : files) {
                String name = f.getName();
                try {
                    pending.add(UUID.fromString(name.substring(0, name.length() - 4)));
                } catch (IllegalArgumentException ignored) {
                    // сторонній файл
                }
            }
        }
    }

    public boolean hasPending(UUID uuid) {
        return pending.contains(uuid);
    }

    public Set<UUID> pendingIds() {
        return Set.copyOf(pending);
    }

    private File fileOf(UUID uuid) {
        return new File(dir, uuid + ".yml");
    }

    public void saveAsync(PlayerSnapshot snapshot) {
        pending.add(snapshot.uuid());
        String yaml = snapshot.toYaml();
        File f = fileOf(snapshot.uuid());
        io.execute(() -> {
            try {
                Files.createDirectories(dir.toPath());
                Files.writeString(f.toPath(), yaml, StandardCharsets.UTF_8);
            } catch (IOException ex) {
                plugin.getLogger().warning("Не вдалося зберегти знімок гравця " + snapshot.uuid() + ": " + ex.getMessage());
            }
        });
    }

    /** Читає вміст файлу в окремому потоці; результат — null, якщо файлу немає. */
    public CompletableFuture<String> readAsync(UUID uuid) {
        File f = fileOf(uuid);
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (!f.exists()) {
                    return null;
                }
                return Files.readString(f.toPath(), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                plugin.getLogger().warning("Не вдалося прочитати знімок " + uuid + ": " + ex.getMessage());
                return null;
            }
        }, io);
    }

    public void deleteAsync(UUID uuid) {
        pending.remove(uuid);
        File f = fileOf(uuid);
        io.execute(() -> {
            try {
                Files.deleteIfExists(f.toPath());
            } catch (IOException ex) {
                plugin.getLogger().warning("Не вдалося видалити знімок " + uuid + ": " + ex.getMessage());
            }
        });
    }

    public void shutdown() {
        io.shutdown();
        try {
            if (!io.awaitTermination(5, TimeUnit.SECONDS)) {
                io.shutdownNow();
            }
        } catch (InterruptedException ex) {
            io.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
