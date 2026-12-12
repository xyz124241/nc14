package de.neptun.combat;

import de.neptun.core.Module;
import de.neptun.core.NeptunCore;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * NeptunCombat: combat tag with a settings menu (/ncombat) and combat zones.
 * A zone is chosen with the combat wand and pushes players in combat out again.
 * It uses only maths on the player position - no blocks, no entities, so nothing shows up in F3+B.
 */
public final class NeptunCombat extends Module implements Listener, TabCompleter {

    private static final Set<String> MSG = Set.of("msg", "tell", "w", "whisper", "m", "t", "r", "reply", "emsg", "etell", "ewhisper", "er", "mail");

    /** A zone: box between two corners (full height of the selection). */
    private record Zone(String name, String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        boolean contains(Location l) {
            if (l.getWorld() == null || !l.getWorld().getName().equals(world)) {
                return false;
            }
            double x = l.getX();
            double y = l.getY();
            double z = l.getZ();
            return x >= Math.min(x1, x2) && x < Math.max(x1, x2) + 1
                    && y >= Math.min(y1, y2) - 1 && y < Math.max(y1, y2) + 2
                    && z >= Math.min(z1, z2) && z < Math.max(z1, z2) + 1;
        }

        double cx() {
            return (Math.min(x1, x2) + Math.max(x1, x2) + 1) / 2.0;
        }

        double cz() {
            return (Math.min(z1, z2) + Math.max(z1, z2) + 1) / 2.0;
        }
    }

    private final Map<UUID, Long> until = new ConcurrentHashMap<>();
    private final Map<String, Zone> zones = new HashMap<>();
    private final Map<UUID, Location[]> selection = new HashMap<>();
    private File zoneFile;
    private NamespacedKey wandKey;
    private int taskId = -1;

    public NeptunCombat(NeptunCore host) {
        super(host, "combat");
    }

    @Override
    public String[] commands() {
        return new String[]{"ncombat"};
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        wandKey = new NamespacedKey(host(), "combat_wand");
        zoneFile = new File(getDataFolder(), "zones.yml");
        loadZones();
        getServer().getPluginManager().registerEvents(this, host());
        taskId = Bukkit.getScheduler().runTaskTimer(host(), this::tick, 20L, 20L).getTaskId();
    }

    @Override
    public void onDisable() {
        if (taskId != -1) {
            Bukkit.getScheduler().cancelTask(taskId);
        }
    }

    // ---------------------------------------------------------------- zones

    private void loadZones() {
        zones.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(zoneFile);
        ConfigurationSection s = y.getConfigurationSection("zones");
        if (s == null) {
            return;
        }
        for (String k : s.getKeys(false)) {
            ConfigurationSection z = s.getConfigurationSection(k);
            if (z != null) {
                zones.put(k.toLowerCase(Locale.ROOT), new Zone(k, z.getString("world", ""), z.getInt("x1"), z.getInt("y1"), z.getInt("z1"),
                        z.getInt("x2"), z.getInt("y2"), z.getInt("z2")));
            }
        }
    }

    private void saveZones() {
        YamlConfiguration y = new YamlConfiguration();
        for (Zone z : zones.values()) {
            String b = "zones." + z.name() + ".";
            y.set(b + "world", z.world());
            y.set(b + "x1", z.x1());
            y.set(b + "y1", z.y1());
            y.set(b + "z1", z.z1());
            y.set(b + "x2", z.x2());
            y.set(b + "y2", z.y2());
            y.set(b + "z2", z.z2());
        }
        try {
            y.save(zoneFile);
        } catch (IOException ex) {
            getLogger().warning("[combat] zones.yml konnte nicht gespeichert werden: " + ex.getMessage());
        }
    }

    private ItemStack wand() {
        ItemStack it = new ItemStack(Material.BLAZE_ROD);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text("Combat wand", NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(Component.text("Left click: corner 1", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Right click: corner 2", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("/ncombat zone create <name>", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private boolean isWand(ItemStack it) {
        return it != null && it.getType() == Material.BLAZE_ROD && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    // ---------------------------------------------------------------- state

    private boolean on(String path) {
        return getConfig().getBoolean(path, true);
    }

    private boolean active(World w) {
        if (!on("enabled")) {
            return false;
        }
        List<String> worlds = getConfig().getStringList("worlds");
        if (!worlds.isEmpty() && worlds.stream().noneMatch(x -> x.equalsIgnoreCase(w.getName()))) {
            return false;
        }
        return host().features() == null || host().features().pluginAllowed("NeptunCore/combat", w.getName());
    }

    private boolean immune(Player p) {
        return (!p.isOp() && p.hasPermission("neptun.combat.bypass")) || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR;
    }

    public boolean tagged(Player p) {
        Long t = until.get(p.getUniqueId());
        if (t == null) {
            return false;
        }
        if (t <= System.currentTimeMillis()) {
            until.remove(p.getUniqueId());
            return false;
        }
        return active(p.getWorld());
    }

    private void tag(Player p) {
        if (immune(p) || !active(p.getWorld())) {
            return;
        }
        long ms = Math.max(1, getConfig().getInt("duration", 15)) * 1000L;
        until.put(p.getUniqueId(), System.currentTimeMillis() + ms);
        if (on("block.elytra") && p.isGliding()) {
            p.setGliding(false);
        }
        if (on("block.fly") && p.isFlying()) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Long> e : new ArrayList<>(until.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) {
                until.remove(e.getKey());
            } else if (e.getValue() <= now) {
                until.remove(e.getKey());
                p.sendActionBar(Component.text("You are out of combat", NamedTextColor.GREEN));
            } else {
                p.sendActionBar(Component.text("Combat: " + ((e.getValue() - now + 999) / 1000) + "s", NamedTextColor.RED));
            }
        }
    }

    // ---------------------------------------------------------------- events

    private static Player shooter(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) {
            return;
        }
        Player attacker = shooter(e.getDamager());
        if (attacker == null || attacker.equals(victim)) {
            return;
        }
        tag(victim);
        tag(attacker);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        until.remove(e.getEntity().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (tagged(p) && on("kill-on-quit")) {
            p.setHealth(0.0);
        }
        until.remove(p.getUniqueId());
        selection.remove(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCommandUse(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!tagged(p)) {
            return;
        }
        String msg = e.getMessage();
        if (msg.length() < 2) {
            return;
        }
        String label = msg.substring(1).trim().split("\\s+")[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }
        boolean block = false;
        if (on("block.commands")) {
            block = true;
            for (String ok : getConfig().getStringList("block.allowed-commands")) {
                if (ok.equalsIgnoreCase(label)) {
                    block = false;
                }
            }
        }
        if (on("block.msg") && MSG.contains(label)) {
            block = true;
        }
        if (block) {
            e.setCancelled(true);
            p.sendActionBar(Component.text("Not possible in combat", NamedTextColor.RED));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent e) {
        if (e.isGliding() && e.getEntity() instanceof Player p && on("block.elytra") && tagged(p)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player p) || !tagged(p)) {
            return;
        }
        if ((e.getEntity() instanceof EnderPearl && on("block.ender-pearl")) || (e.getEntity() instanceof WindCharge && on("block.wind-charge"))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEat(PlayerItemConsumeEvent e) {
        if (e.getItem().getType() == Material.CHORUS_FRUIT && on("block.chorus-fruit") && tagged(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        ItemStack it = e.getItem();
        // combat wand: pick the corners of a zone
        if (isWand(it) && (p.isOp() || p.hasPermission("neptun.combat.admin"))) {
            Action a = e.getAction();
            if ((a == Action.LEFT_CLICK_BLOCK || a == Action.RIGHT_CLICK_BLOCK) && e.getClickedBlock() != null) {
                e.setCancelled(true);
                Location[] sel = selection.computeIfAbsent(p.getUniqueId(), k -> new Location[2]);
                int i = a == Action.LEFT_CLICK_BLOCK ? 0 : 1;
                sel[i] = e.getClickedBlock().getLocation();
                p.sendActionBar(Component.text("Corner " + (i + 1) + " set", NamedTextColor.GREEN));
            }
            return;
        }
        if (it == null || !tagged(p)) {
            return;
        }
        Action a = e.getAction();
        boolean right = a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK;
        if (!right) {
            return;
        }
        if (it.getType() == Material.END_CRYSTAL && on("block.end-crystal")) {
            e.setCancelled(true);
        } else if (it.getType() == Material.TRIDENT && on("block.trident") && it.containsEnchantment(Enchantment.RIPTIDE)) {
            e.setCancelled(true);
        } else if (it.getType() == Material.ENDER_PEARL && on("block.ender-pearl")) {
            e.setCancelled(true);
        } else if (it.getType() == Material.WIND_CHARGE && on("block.wind-charge")) {
            e.setCancelled(true);
        } else if (it.getType() == Material.CHORUS_FRUIT && on("block.chorus-fruit")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (!tagged(p)) {
            return;
        }
        switch (e.getCause().name()) {
            case "ENDER_PEARL" -> {
                if (on("block.ender-pearl")) {
                    e.setCancelled(true);
                }
            }
            case "CHORUS_FRUIT" -> {
                if (on("block.chorus-fruit")) {
                    e.setCancelled(true);
                }
            }
            case "COMMAND", "PLUGIN" -> {
                if (on("block.teleport")) {
                    e.setCancelled(true);
                }
            }
            default -> {
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (zones.isEmpty() || !on("push.enabled") || e.getTo() == null) {
            return;
        }
        Location to = e.getTo();
        Location from = e.getFrom();
        if (to.getBlockX() == from.getBlockX() && to.getBlockZ() == from.getBlockZ() && to.getBlockY() == from.getBlockY()) {
            return;
        }
        Player p = e.getPlayer();
        if (!tagged(p)) {
            return;
        }
        for (Zone z : zones.values()) {
            if (!z.contains(to)) {
                continue;
            }
            double strength = getConfig().getDouble("push.strength", 0.9);
            Vector away;
            if (!z.contains(from)) {
                // walks in: stay where you were and get pushed back
                e.setTo(from);
                away = from.toVector().subtract(to.toVector()).setY(0);
                if (away.lengthSquared() < 1.0E-6) {
                    away = new Vector(from.getX() - z.cx(), 0, from.getZ() - z.cz());
                }
            } else {
                // already inside (hit inside the zone): away from the middle
                away = new Vector(to.getX() - z.cx(), 0, to.getZ() - z.cz());
            }
            if (away.lengthSquared() < 1.0E-6) {
                away = new Vector(1, 0, 0);
            }
            Vector v = away.normalize().multiply(strength).setY(0.25);
            Bukkit.getScheduler().runTask(host(), () -> p.setVelocity(v));
            return;
        }
    }

    // ---------------------------------------------------------------- command

    private boolean admin(CommandSender s) {
        return !(s instanceof Player p) || p.isOp() || p.hasPermission("neptun.combat.admin");
    }

    private void say(CommandSender s, String text) {
        s.sendMessage(Component.text(text, NamedTextColor.GRAY));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (!admin(sender)) {
            return true; // players get nothing
        }
        if (a.length == 0) {
            if (sender instanceof Player p) {
                openMenu(p);
            } else {
                say(sender, "/ncombat [on|off|wand|zone create|delete|list|reload]");
            }
            return true;
        }
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "on", "off" -> {
                getConfig().set("enabled", a[0].equalsIgnoreCase("on"));
                saveConfig();
                say(sender, "Combat is " + (a[0].equalsIgnoreCase("on") ? "ON" : "OFF") + ".");
            }
            case "reload" -> {
                reloadConfig();
                loadZones();
                say(sender, "Combat reloaded.");
            }
            case "wand" -> {
                if (sender instanceof Player p) {
                    p.getInventory().addItem(wand());
                } else {
                    say(sender, "Only players.");
                }
            }
            case "zone" -> zone(sender, a);
            default -> say(sender, "/ncombat [on|off|wand|zone create|delete|list|reload]");
        }
        return true;
    }

    private void zone(CommandSender sender, String[] a) {
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        switch (sub) {
            case "create" -> {
                if (!(sender instanceof Player p) || a.length < 3) {
                    say(sender, "/ncombat zone create <name>  (first choose two corners with /ncombat wand)");
                    return;
                }
                Location[] sel = selection.get(p.getUniqueId());
                if (sel == null || sel[0] == null || sel[1] == null || !sel[0].getWorld().equals(sel[1].getWorld())) {
                    say(p, "Choose both corners with the wand first (same world).");
                    return;
                }
                zones.put(a[2].toLowerCase(Locale.ROOT), new Zone(a[2], sel[0].getWorld().getName(), sel[0].getBlockX(), sel[0].getBlockY(), sel[0].getBlockZ(),
                        sel[1].getBlockX(), sel[1].getBlockY(), sel[1].getBlockZ()));
                saveZones();
                say(p, "Zone '" + a[2] + "' saved. Players in combat are pushed out of it.");
            }
            case "delete" -> {
                if (a.length < 3 || zones.remove(a[2].toLowerCase(Locale.ROOT)) == null) {
                    say(sender, "Zone not found.");
                    return;
                }
                saveZones();
                say(sender, "Zone deleted.");
            }
            default -> {
                if (zones.isEmpty()) {
                    say(sender, "No zones.");
                }
                for (Zone z : zones.values()) {
                    say(sender, z.name() + " (" + z.world() + " " + z.x1() + "," + z.y1() + "," + z.z1() + " -> " + z.x2() + "," + z.y2() + "," + z.z2() + ")");
                }
            }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (!admin(sender)) {
            return out;
        }
        if (a.length == 1) {
            out.addAll(List.of("on", "off", "wand", "zone", "reload"));
        } else if (a.length == 2 && a[0].equalsIgnoreCase("zone")) {
            out.addAll(List.of("create", "delete", "list"));
        } else if (a.length == 3 && a[0].equalsIgnoreCase("zone") && a[1].equalsIgnoreCase("delete")) {
            for (Zone z : zones.values()) {
                out.add(z.name());
            }
        }
        String last = a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }

    // ---------------------------------------------------------------- menu

    private static final class Menu implements InventoryHolder {
        final Inventory inv;
        final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();

        Menu(int rows, String title) {
            inv = Bukkit.createInventory(this, rows * 9, Component.text(title));
        }

        void set(int slot, ItemStack item, Consumer<InventoryClickEvent> action) {
            inv.setItem(slot, item);
            if (action != null) {
                actions.put(slot, action);
            }
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text(name, NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
        List<Component> lines = new ArrayList<>();
        for (String l : lore) {
            lines.add(Component.text(l, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lines);
        it.setItemMeta(meta);
        return it;
    }

    private void flag(Menu m, Player p, int slot, String label, String path, String... lore) {
        boolean v = getConfig().getBoolean(path, true);
        m.set(slot, item(v ? Material.LIME_DYE : Material.GRAY_DYE, label + ": " + (v ? "ON" : "OFF"), lore), e -> {
            getConfig().set(path, !v);
            saveConfig();
            openMenu(p);
        });
    }

    private void openMenu(Player p) {
        Menu m = new Menu(4, "Combat");
        flag(m, p, 10, "Combat", "enabled", "Whole combat system on/off", "(per world: /nworld)");
        int dur = getConfig().getInt("duration", 15);
        m.set(11, item(Material.CLOCK, "Combat time: " + dur + "s", "Left click +5s, right click -5s"), e -> {
            int d = dur + (e.isLeftClick() ? 5 : -5);
            getConfig().set("duration", Math.max(5, Math.min(120, d)));
            saveConfig();
            openMenu(p);
        });
        flag(m, p, 12, "Kill on quit", "kill-on-quit", "Leaving in combat = death");
        flag(m, p, 13, "Block ALL commands", "block.commands", "Allowed ones: allowed-commands in config.yml");
        flag(m, p, 14, "Block /msg", "block.msg", "/msg /tell /w /r ...");
        flag(m, p, 15, "Block elytra", "block.elytra");
        flag(m, p, 16, "Block ender pearl", "block.ender-pearl");
        flag(m, p, 19, "Block wind charge", "block.wind-charge");
        flag(m, p, 20, "Block end crystal", "block.end-crystal", "Placing crystals");
        flag(m, p, 21, "Block chorus fruit", "block.chorus-fruit");
        flag(m, p, 22, "Block trident", "block.trident", "Riptide");
        flag(m, p, 23, "Block teleport", "block.teleport", "Teleport commands and plugins");
        flag(m, p, 24, "Block flying", "block.fly");
        flag(m, p, 25, "Zone push", "push.enabled", "Zones push players in combat out");
        double str = getConfig().getDouble("push.strength", 0.9);
        m.set(26, item(Material.PISTON, "Push strength: " + String.format(Locale.ROOT, "%.1f", str), "Left click +0.1, right click -0.1"), e -> {
            double d = Math.round((str + (e.isLeftClick() ? 0.1 : -0.1)) * 10.0) / 10.0;
            getConfig().set("push.strength", Math.max(0.1, Math.min(3.0, d)));
            saveConfig();
            openMenu(p);
        });
        m.set(30, item(Material.BLAZE_ROD, "Get the combat wand", "Left click = corner 1, right click = corner 2", "then /ncombat zone create <name>"), e -> {
            p.getInventory().addItem(wand());
            p.closeInventory();
        });
        m.set(31, item(Material.BARRIER, "Close"), e -> p.closeInventory());
        m.set(32, item(Material.MAP, "Zones: " + zones.size(), "/ncombat zone list | delete <name>"), null);
        p.openInventory(m.inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu m)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !admin(p)) {
            e.getWhoClicked().closeInventory();
            return;
        }
        if (e.getClickedInventory() == e.getView().getTopInventory()) {
            Consumer<InventoryClickEvent> act = m.actions.get(e.getSlot());
            if (act != null) {
                act.accept(e);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) {
            e.setCancelled(true);
        }
    }
}
