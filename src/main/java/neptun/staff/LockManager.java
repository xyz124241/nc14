package de.neptun.staff;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * /lock &lt;player&gt; [tp2me|tp2] and /unlock &lt;player&gt; [tpback].
 * A locked player and the one who locked him only see each other's chat; everything else is hidden.
 * The locked player can use no command at all (no /sv, /mv, /tp, /tpa, /rtp, /msg ...).
 */
final class LockManager implements Listener {

    /** locked player -> who locked him, and where he was. */
    private record Lock(UUID by, Location back) {
    }

    private final NeptunStaff staff;
    private final Map<UUID, Lock> locks = new ConcurrentHashMap<>();
    /** players who were unlocked while offline and want to be sent back when they join. */
    private final Map<UUID, Location> pendingBack = new HashMap<>();
    private final File file;

    LockManager(NeptunStaff staff) {
        this.staff = staff;
        this.file = new File(staff.getDataFolder(), "locks.yml");
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("locks");
        if (s != null) {
            for (String k : s.getKeys(false)) {
                try {
                    UUID locked = UUID.fromString(k);
                    UUID by = UUID.fromString(s.getString(k + ".by", ""));
                    locks.put(locked, new Lock(by, s.getLocation(k + ".back")));
                } catch (IllegalArgumentException ignored) {
                    // broken entry
                }
            }
        }
        ConfigurationSection pb = y.getConfigurationSection("pending-back");
        if (pb != null) {
            for (String k : pb.getKeys(false)) {
                try {
                    Location l = pb.getLocation(k);
                    if (l != null) {
                        pendingBack.put(UUID.fromString(k), l);
                    }
                } catch (IllegalArgumentException ignored) {
                    // broken entry
                }
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Lock> e : locks.entrySet()) {
            y.set("locks." + e.getKey() + ".by", e.getValue().by().toString());
            y.set("locks." + e.getKey() + ".back", e.getValue().back());
        }
        for (Map.Entry<UUID, Location> e : pendingBack.entrySet()) {
            y.set("pending-back." + e.getKey(), e.getValue());
        }
        try {
            y.save(file);
        } catch (IOException ex) {
            staff.getLogger().warning("[staff] locks.yml konnte nicht gespeichert werden: " + ex.getMessage());
        }
    }

    private static void say(CommandSender s, String text) {
        s.sendMessage(Component.text(text, NamedTextColor.GRAY));
    }

    private boolean isLocker(UUID id) {
        for (Lock l : locks.values()) {
            if (l.by().equals(id)) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- commands

    void lock(CommandSender sender, String[] a) {
        if (!(sender instanceof Player p)) {
            say(sender, "Only players.");
            return;
        }
        if (!staff.allowed(p, "neptun.lock")) {
            return;
        }
        if (a.length < 1) {
            say(p, "/lock <player> [tp2me|tp2]   tp2me = he comes to you (default), tp2 = you go to him");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null || t.equals(p)) {
            say(p, "Player not found.");
            return;
        }
        if (locks.containsKey(t.getUniqueId())) {
            say(p, t.getName() + " is already locked.");
            return;
        }
        if (isLocker(t.getUniqueId()) || locks.containsKey(p.getUniqueId())) {
            say(p, "Not possible right now.");
            return;
        }
        boolean toMe = a.length < 2 || !a[1].equalsIgnoreCase("tp2");
        locks.put(t.getUniqueId(), new Lock(p.getUniqueId(), t.getLocation().clone()));
        save();
        if (toMe) {
            t.teleport(p.getLocation());
        } else {
            p.teleport(t.getLocation());
        }
        say(t, "You are locked. You can only write with " + p.getName() + " now.");
        say(p, t.getName() + " is locked. Only you two see each other's chat. /unlock " + t.getName() + " [tpback] to end it.");
    }

    void unlock(CommandSender sender, String[] a) {
        if (sender instanceof Player p && !staff.allowed(p, "neptun.lock")) {
            return;
        }
        if (a.length < 1) {
            say(sender, "/unlock <player> [tpback]");
            return;
        }
        OfflinePlayer t = Bukkit.getOfflinePlayer(a[0]);
        Lock l = locks.remove(t.getUniqueId());
        if (l == null) {
            say(sender, a[0] + " is not locked.");
            return;
        }
        boolean back = a.length >= 2 && a[1].equalsIgnoreCase("tpback");
        Player online = t.getPlayer();
        if (online != null) {
            if (back && l.back() != null) {
                online.teleport(l.back());
            }
            say(online, "You are unlocked.");
        } else if (back && l.back() != null) {
            pendingBack.put(t.getUniqueId(), l.back());
        }
        save();
        say(sender, a[0] + " is unlocked" + (back ? " (and sent back)." : "."));
    }

    List<String> lockedNames() {
        List<String> out = new ArrayList<>();
        for (UUID id : locks.keySet()) {
            String n = Bukkit.getOfflinePlayer(id).getName();
            if (n != null) {
                out.add(n);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- events

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChat(AsyncChatEvent e) {
        if (locks.isEmpty()) {
            return;
        }
        Player sender = e.getPlayer();
        UUID id = sender.getUniqueId();
        Lock own = locks.get(id);
        if (own != null) {
            // locked player: only the one who locked him sees it
            e.viewers().removeIf(v -> v instanceof Player pl && !pl.getUniqueId().equals(id) && !pl.getUniqueId().equals(own.by()));
        } else if (isLocker(id)) {
            // the locker: only his locked players see it
            e.viewers().removeIf(v -> v instanceof Player pl && !pl.getUniqueId().equals(id)
                    && !(locks.containsKey(pl.getUniqueId()) && locks.get(pl.getUniqueId()).by().equals(id)));
        } else {
            // everybody else: locked players and lockers do not see it
            e.viewers().removeIf(v -> v instanceof Player pl && (locks.containsKey(pl.getUniqueId()) || isLocker(pl.getUniqueId())));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (locks.containsKey(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
            say(e.getPlayer(), "You are locked. You can only chat.");
        }
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        if (!locks.containsKey(e.getPlayer().getUniqueId())) {
            return;
        }
        switch (e.getCause().name()) {
            case "NETHER_PORTAL", "END_PORTAL", "END_GATEWAY", "ENDER_PEARL", "CHORUS_FRUIT" -> e.setCancelled(true);
            default -> {
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Location back = pendingBack.remove(e.getPlayer().getUniqueId());
        if (back != null) {
            save();
            Bukkit.getScheduler().runTaskLater(staff.host(), () -> e.getPlayer().teleport(back), 5L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Lock l = locks.get(e.getPlayer().getUniqueId());
        if (l != null) {
            Player by = Bukkit.getPlayer(l.by());
            if (by != null) {
                say(by, e.getPlayer().getName() + " (locked) left the server. The lock stays.");
            }
        }
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
