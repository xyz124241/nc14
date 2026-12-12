package de.neptun.staff;

import de.neptun.core.Module;
import de.neptun.core.NeptunCore;
import de.simpleverse.SimpleVerse;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * NeptunStaff: small admin tools.
 * <ul>
 * <li>/survival /creative /spec /adventure - game modes, allowed per rank (permission neptun.gm.&lt;mode&gt;, set in /nrank)</li>
 * <li>/tempmute /unmute - temporary chat mute</li>
 * <li>/tp2 &lt;player&gt; - teleport yourself to somebody (never somebody to you)</li>
 * <li>/nop - who is op, and in which world</li>
 * <li>/nrank - which rank may enter / see a world, which rank may use which game mode</li>
 * </ul>
 */
public final class NeptunStaff extends Module implements Listener, TabCompleter {

    private static final String[] MODES = {"survival", "creative", "spectator", "adventure"};
    private static final List<String> MUTE_BLOCKED = List.of("msg", "tell", "w", "whisper", "m", "t", "r", "reply", "me", "say", "emsg", "etell", "ewhisper", "er", "mail");

    private final Map<UUID, Long> mutes = new ConcurrentHashMap<>();
    private final Map<UUID, Consumer<String>> prompts = new ConcurrentHashMap<>();
    private File muteFile;
    private LockManager locks;

    public NeptunStaff(NeptunCore host) {
        super(host, "staff");
    }

    @Override
    public String[] commands() {
        return new String[]{"survival", "creative", "spec", "adventure", "tempmute", "unmute", "tp2", "nop", "nrank", "warn", "lock", "unlock"};
    }

    @Override
    public void onEnable() {
        muteFile = new File(getDataFolder(), "mutes.yml");
        YamlConfiguration y = YamlConfiguration.loadConfiguration(muteFile);
        for (String k : y.getKeys(false)) {
            try {
                mutes.put(UUID.fromString(k), y.getLong(k));
            } catch (IllegalArgumentException ignored) {
                // broken line
            }
        }
        locks = new LockManager(this);
        getServer().getPluginManager().registerEvents(this, host());
        getServer().getPluginManager().registerEvents(locks, host());
    }

    @Override
    public void onDisable() {
        saveMutes();
    }

    // ---------------------------------------------------------------- helpers

    private SimpleVerse sv() {
        return host().module("simpleverse") instanceof SimpleVerse s ? s : null;
    }

    private boolean admin(CommandSender s) {
        SimpleVerse sv = sv();
        return !(s instanceof Player) || (sv != null && sv.isOwner(s)) || s.hasPermission("neptun.staff.admin");
    }

    /** Players without the right get NO message (the commands of OPs are invisible for them). OPs get a hint. */
    private void deny(CommandSender s) {
        if (!(s instanceof Player p) || p.isOp()) {
            say(s, "You have no permission for this.");
        }
    }

    /** op, owner, staff admin or the permission. Silent for players without it. */
    boolean allowed(Player p, String perm) {
        if (p.isOp() || p.hasPermission(perm) || admin(p)) {
            return true;
        }
        return false;
    }

    private void say(CommandSender s, String text) {
        s.sendMessage(Component.text(text, NamedTextColor.GRAY));
    }

    private void saveMutes() {
        YamlConfiguration y = new YamlConfiguration();
        long now = System.currentTimeMillis();
        mutes.forEach((id, until) -> {
            if (until > now) {
                y.set(id.toString(), until);
            }
        });
        try {
            y.save(muteFile);
        } catch (IOException e) {
            getLogger().warning("mutes.yml not saved: " + e.getMessage());
        }
    }

    private static long parseTime(String s) {
        try {
            String t = s.toLowerCase(Locale.ROOT);
            long n = Long.parseLong(t.replaceAll("[^0-9]", ""));
            if (n <= 0) {
                return -1;
            }
            if (t.endsWith("s")) {
                return n * 1000L;
            } else if (t.endsWith("h")) {
                return n * 3_600_000L;
            } else if (t.endsWith("d")) {
                return n * 86_400_000L;
            } else if (t.endsWith("w")) {
                return n * 604_800_000L;
            }
            return n * 60_000L; // "10" and "10m" = minutes
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String left(long ms) {
        long s = Math.max(1, ms / 1000);
        if (s >= 86400) {
            return (s / 86400) + "d " + ((s % 86400) / 3600) + "h";
        } else if (s >= 3600) {
            return (s / 3600) + "h " + ((s % 3600) / 60) + "m";
        } else if (s >= 60) {
            return (s / 60) + "m " + (s % 60) + "s";
        }
        return s + "s";
    }

    // ---------------------------------------------------------------- commands

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        switch (cmd.getName().toLowerCase(Locale.ROOT)) {
            case "survival" -> gamemode(sender, a, GameMode.SURVIVAL, "survival");
            case "creative" -> gamemode(sender, a, GameMode.CREATIVE, "creative");
            case "spec" -> gamemode(sender, a, GameMode.SPECTATOR, "spectator");
            case "adventure" -> gamemode(sender, a, GameMode.ADVENTURE, "adventure");
            case "tempmute" -> tempmute(sender, a);
            case "unmute" -> unmute(sender, a);
            case "tp2" -> tp2(sender, a);
            case "warn" -> warn(sender, a);
            case "lock" -> locks.lock(sender, a);
            case "unlock" -> locks.unlock(sender, a);
            case "nop" -> {
                if (!(sender instanceof Player p) || !admin(p)) {
                    deny(sender);
                } else {
                    openOps(p, 0);
                }
            }
            case "nrank" -> {
                if (!(sender instanceof Player p) || !admin(p)) {
                    deny(sender);
                } else {
                    openRankMain(p);
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void gamemode(CommandSender sender, String[] a, GameMode mode, String node) {
        // always your own game mode - no name behind the command
        if (!(sender instanceof Player p)) {
            say(sender, "Only players.");
            return;
        }
        // op (also op in only this world) or the rank has neptun.gm.<mode>
        if (!p.isOp() && !p.hasPermission("neptun.gm." + node)) {
            return;
        }
        p.setGameMode(mode);
    }

    private void warn(CommandSender sender, String[] a) {
        if (sender instanceof Player p && !allowed(p, "neptun.warn")) {
            return;
        }
        if (a.length < 1) {
            say(sender, "/warn <player> [reason]");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null) {
            say(sender, "Player not found.");
            return;
        }
        if (a.length >= 2) {
            String reason = String.join(" ", java.util.Arrays.copyOfRange(a, 1, a.length));
            t.sendMessage(Component.text("You get warned by the server team >> reason: " + reason, NamedTextColor.RED));
        } else {
            t.sendMessage(Component.text("You got a warning from the server team.", NamedTextColor.RED));
        }
        // nobody else is told - not the other players, not who warned
        say(sender, t.getName() + " was warned.");
    }

    private void tempmute(CommandSender sender, String[] a) {
        if (!sender.hasPermission("neptun.tempmute") && !admin(sender)) {
            return;
        }
        if (a.length < 2) {
            say(sender, "/tempmute <player> <time: 30s, 10m, 2h, 1d, 1w> [reason]");
            return;
        }
        OfflinePlayer t = Bukkit.getOfflinePlayer(a[0]);
        if (!t.isOnline() && !t.hasPlayedBefore()) {
            say(sender, "Player '" + a[0] + "' has never joined.");
            return;
        }
        long ms = parseTime(a[1]);
        if (ms < 0) {
            say(sender, "Time like 30s, 10m, 2h, 1d, 1w");
            return;
        }
        mutes.put(t.getUniqueId(), System.currentTimeMillis() + ms);
        saveMutes();
        say(sender, a[0] + " is muted for " + left(ms) + ".");
        if (t.getPlayer() != null) {
            String reason = a.length > 2 ? " (" + String.join(" ", java.util.Arrays.copyOfRange(a, 2, a.length)) + ")" : "";
            say(t.getPlayer(), "You are muted for " + left(ms) + reason + ".");
        }
    }

    private void unmute(CommandSender sender, String[] a) {
        if (!sender.hasPermission("neptun.tempmute") && !admin(sender)) {
            return;
        }
        if (a.length < 1) {
            say(sender, "/unmute <player>");
            return;
        }
        OfflinePlayer t = Bukkit.getOfflinePlayer(a[0]);
        say(sender, mutes.remove(t.getUniqueId()) != null ? a[0] + " can write again." : a[0] + " is not muted.");
        saveMutes();
    }

    private void tp2(CommandSender sender, String[] a) {
        if (!(sender instanceof Player p)) {
            say(sender, "Only players.");
            return;
        }
        if (!p.hasPermission("neptun.tp2") && !admin(p)) {
            return;
        }
        if (a.length != 1) {
            say(sender, "/tp2 <player>  (you go to him - nobody else is teleported)");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null || t.equals(p)) {
            say(sender, "Player not found.");
            return;
        }
        SimpleVerse sv = sv();
        if (sv != null && !sv.canEnter(p, t.getWorld())) {
            return; // silent
        }
        p.teleport(t.getLocation());
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        if (a.length == 1 && !name.equals("nop") && !name.equals("nrank")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(a[0].toLowerCase(Locale.ROOT))) {
                    out.add(p.getName());
                }
            }
        } else if (a.length == 2 && name.equals("tempmute")) {
            out.addAll(List.of("10m", "1h", "1d", "1w"));
        } else if (a.length == 2 && name.equals("lock")) {
            out.addAll(List.of("tp2me", "tp2"));
        } else if (a.length == 2 && name.equals("unlock")) {
            out.add("tpback");
        }
        if (a.length == 1 && name.equals("unlock")) {
            out.clear();
            out.addAll(locks.lockedNames());
        }
        if (a.length == 1 && (name.equals("survival") || name.equals("creative") || name.equals("spec") || name.equals("adventure"))) {
            out.clear();
        }
        return out;
    }

    // ---------------------------------------------------------------- mute

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Consumer<String> done = prompts.remove(e.getPlayer().getUniqueId());
        if (done != null) {
            e.setCancelled(true);
            String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
            Bukkit.getScheduler().runTask(host(), () -> done.accept(text.equalsIgnoreCase("cancel") || text.isEmpty() ? null : text));
            return;
        }
        Long until = mutes.get(e.getPlayer().getUniqueId());
        if (until == null) {
            return;
        }
        if (until <= System.currentTimeMillis()) {
            mutes.remove(e.getPlayer().getUniqueId());
            return;
        }
        e.setCancelled(true);
        say(e.getPlayer(), "You are muted for another " + left(until - System.currentTimeMillis()) + ".");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommandUse(PlayerCommandPreprocessEvent e) {
        Long until = mutes.get(e.getPlayer().getUniqueId());
        if (until == null || until <= System.currentTimeMillis()) {
            return;
        }
        String label = e.getMessage().substring(1).trim().split("\\s+")[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }
        if (MUTE_BLOCKED.contains(label)) {
            e.setCancelled(true);
            say(e.getPlayer(), "You are muted for another " + left(until - System.currentTimeMillis()) + ".");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        prompts.remove(e.getPlayer().getUniqueId());
    }

    private void ask(Player p, String question, Consumer<String> done) {
        p.closeInventory();
        prompts.put(p.getUniqueId(), done);
        say(p, question + " (type cancel to stop)");
    }

    // ---------------------------------------------------------------- menu base

    static final class Menu implements InventoryHolder {
        final Inventory inv;
        final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();

        Menu(int rows, String title) {
            inv = Bukkit.createInventory(this, rows * 9, Component.text(title));
        }

        Menu set(int slot, ItemStack item, Consumer<InventoryClickEvent> action) {
            inv.setItem(slot, item);
            if (action != null) {
                actions.put(slot, action);
            }
            return this;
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
        if (lore.length > 0) {
            List<Component> lines = new ArrayList<>();
            for (String l : lore) {
                lines.add(Component.text(l, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            }
            meta.lore(lines);
        }
        it.setItemMeta(meta);
        return it;
    }

    private static ItemStack toggle(boolean on, String name, String... lore) {
        return item(on ? Material.LIME_DYE : Material.GRAY_DYE, name + ": " + (on ? "ON" : "OFF"), lore);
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

    // ---------------------------------------------------------------- /nop : who is op, where

    private void openOps(Player p, int page) {
        SimpleVerse sv = sv();
        if (sv == null) {
            say(p, "The simpleverse module is not running.");
            return;
        }
        List<OfflinePlayer> ops = new ArrayList<>();
        for (UUID id : sv.store().known()) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(id);
            for (String key : sv.opKeys()) {
                if (sv.opInKey(op, key)) {
                    ops.add(op);
                    break;
                }
            }
        }
        ops.sort((x, y) -> String.valueOf(x.getName()).compareToIgnoreCase(String.valueOf(y.getName())));
        int pages = Math.max(1, (ops.size() + 44) / 45);
        int pg = Math.max(0, Math.min(page, pages - 1));
        Menu m = new Menu(6, "Ops (" + ops.size() + ")");
        for (int i = 0; i < 45 && pg * 45 + i < ops.size(); i++) {
            OfflinePlayer op = ops.get(pg * 45 + i);
            List<String> where = new ArrayList<>();
            for (String key : sv.opKeys()) {
                if (sv.opInKey(op, key)) {
                    where.add(key);
                }
            }
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta sm = (SkullMeta) head.getItemMeta();
            sm.setOwningPlayer(op);
            sm.displayName(Component.text(String.valueOf(op.getName()), NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
            sm.lore(List.of(Component.text("Op in: " + String.join(", ", where), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Click: choose the worlds", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
            head.setItemMeta(sm);
            m.set(i, head, e -> openOpWorlds(p, op));
        }
        if (pg > 0) {
            m.set(45, item(Material.ARROW, "Previous page"), e -> openOps(p, pg - 1));
        }
        m.set(49, item(Material.NAME_TAG, "Add a player", "Type a name in the chat,", "then choose the worlds where he is op"), e ->
                ask(p, "Name of the player", name -> {
                    if (name == null) {
                        openOps(p, pg);
                        return;
                    }
                    OfflinePlayer t = Bukkit.getOfflinePlayer(name);
                    if (!t.isOnline() && !t.hasPlayedBefore()) {
                        say(p, "Player '" + name + "' has never joined.");
                        openOps(p, pg);
                        return;
                    }
                    openOpWorlds(p, t);
                }));
        if (pg < pages - 1) {
            m.set(53, item(Material.ARROW, "Next page"), e -> openOps(p, pg + 1));
        }
        p.openInventory(m.inv);
    }

    private void openOpWorlds(Player p, OfflinePlayer target) {
        SimpleVerse sv = sv();
        List<String> keys = sv.opKeys();
        Menu m = new Menu(6, "Op: " + target.getName());
        for (int i = 0; i < 45 && i < keys.size(); i++) {
            String key = keys.get(i);
            boolean on = sv.opInKey(target, key);
            m.set(i, toggle(on, key, on ? "He is op in this world" : "He is no op in this world", "Click to change"), e -> {
                sv.setOpInKey(target, key, !on);
                openOpWorlds(p, target);
            });
        }
        m.set(46, item(Material.LIME_CONCRETE, "Op in all worlds"), e -> {
            keys.forEach(k -> sv.setOpInKey(target, k, true));
            openOpWorlds(p, target);
        });
        m.set(47, item(Material.RED_CONCRETE, "Op nowhere"), e -> {
            keys.forEach(k -> sv.setOpInKey(target, k, false));
            openOpWorlds(p, target);
        });
        m.set(49, item(Material.OAK_DOOR, "Back"), e -> openOps(p, 0));
        p.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- /nrank : worlds and game modes per rank

    private boolean lpMissing(Player p) {
        if (Bukkit.getPluginManager().getPlugin("LuckPerms") == null) {
            say(p, "This needs LuckPerms (the ranks are LuckPerms groups).");
            return true;
        }
        return false;
    }

    /** The ranks shown in the menus: the ones picked in "Shown ranks", or all LuckPerms groups when none is picked. */
    private List<String> ranks() {
        List<String> all = Lp.groups();
        List<String> picked = getConfig().getStringList("ranks");
        if (picked.isEmpty()) {
            return all;
        }
        List<String> out = new ArrayList<>();
        for (String g : all) {
            if (picked.contains(g)) {
                out.add(g);
            }
        }
        return out;
    }

    private void toggleShownRank(String g) {
        List<String> picked = new ArrayList<>(getConfig().getStringList("ranks"));
        if (!picked.remove(g)) {
            picked.add(g);
        }
        getConfig().set("ranks", picked);
        saveConfig();
    }

    private void openRankMain(Player p) {
        Menu m = new Menu(3, "Ranks");
        m.set(10, item(Material.GRASS_BLOCK, "Worlds", "Which rank may ENTER a world", "and which rank SEES it in /sv"), e -> openRankWorlds(p));
        m.set(13, item(Material.DIAMOND_SWORD, "Game modes", "Which rank may use", "/survival /creative /spec /adventure"), e -> openRankGroups(p));
        m.set(16, item(Material.NAME_TAG, "Shown ranks", "You have many ranks? Pick the ones", "that appear in these menus", "(nothing picked = all)"), e -> openShownRanks(p, 0));
        m.set(22, item(Material.BARRIER, "Close"), e -> p.closeInventory());
        p.openInventory(m.inv);
    }

    /** Fills slots 0-44 with one page of a list and puts "previous / next" into the bottom row. Returns the page used. */
    private int pager(Menu m, int size, int page, java.util.function.IntConsumer pageOpen) {
        int pages = Math.max(1, (size + 44) / 45);
        int pg = Math.max(0, Math.min(page, pages - 1));
        if (pg > 0) {
            m.set(45, item(Material.ARROW, "Previous page"), e -> pageOpen.accept(pg - 1));
        }
        if (pg < pages - 1) {
            m.set(53, item(Material.ARROW, "Next page"), e -> pageOpen.accept(pg + 1));
        }
        m.set(48, item(Material.PAPER, "Page " + (pg + 1) + " / " + pages), null);
        return pg;
    }

    private void openShownRanks(Player p, int page) {
        if (lpMissing(p)) {
            return;
        }
        List<String> all = Lp.groups();
        List<String> picked = getConfig().getStringList("ranks");
        Menu m = new Menu(6, "Shown ranks (green = shown)");
        int pg = pager(m, all.size(), page, n -> openShownRanks(p, n));
        for (int i = 0; i < 45 && pg * 45 + i < all.size(); i++) {
            String g = all.get(pg * 45 + i);
            m.set(i, toggle(picked.contains(g), g, "Click: show / hide in the menus"), e -> {
                toggleShownRank(g);
                openShownRanks(p, pg);
            });
        }
        m.set(49, item(Material.OAK_DOOR, "Back"), e -> openRankMain(p));
        m.set(50, item(Material.PAPER, "Show all ranks (clear)"), e -> {
            getConfig().set("ranks", new ArrayList<String>());
            saveConfig();
            openShownRanks(p, 0);
        });
        p.openInventory(m.inv);
    }

    private void openRankWorlds(Player p) {
        SimpleVerse sv = sv();
        if (sv == null) {
            say(p, "The simpleverse module is not running.");
            return;
        }
        Menu m = new Menu(6, "Worlds");
        int slot = 0;
        for (World w : Bukkit.getWorlds()) {
            if (slot >= 45) {
                break;
            }
            if (!sv.worlds().group(w.getName()).equals(w.getName())) {
                continue; // Nether / End follow their main world
            }
            List<String> enter = sv.worlds().ranks(w, "enter");
            List<String> see = sv.worlds().ranks(w, "see");
            m.set(slot++, item(Material.GRASS_BLOCK, w.getName(),
                    "Enter: " + (enter.isEmpty() ? "everybody" : enter.size() + " ranks"),
                    "Seen by: " + (see.isEmpty() ? "everybody" : see.size() + " ranks"),
                    "Click to change"), e -> openRankWorld(p, w));
        }
        m.set(49, item(Material.OAK_DOOR, "Back"), e -> openRankMain(p));
        p.openInventory(m.inv);
    }

    private void openRankWorld(Player p, World w) {
        SimpleVerse sv = sv();
        Menu m = new Menu(3, "World " + w.getName());
        List<String> enter = sv.worlds().ranks(w, "enter");
        List<String> see = sv.worlds().ranks(w, "see");
        m.set(10, item(Material.IRON_DOOR, "Who may ENTER", enter.isEmpty() ? "everybody" : String.join(", ", enter), "Click to change"), e -> openRankWorldList(p, w, "enter", 0));
        m.set(13, item(Material.ENDER_EYE, "Who SEES the world", see.isEmpty() ? "everybody" : String.join(", ", see), "Click to change"), e -> openRankWorldList(p, w, "see", 0));
        m.set(16, item(Material.PAPER, "Everybody (clear all)", "Nobody selected = everybody"), e -> {
            sv.worlds().clearRanks(w);
            openRankWorld(p, w);
        });
        m.set(22, item(Material.OAK_DOOR, "Back"), e -> openRankWorlds(p));
        p.openInventory(m.inv);
    }

    private void openRankWorldList(Player p, World w, String kind, int page) {
        if (lpMissing(p)) {
            return;
        }
        SimpleVerse sv = sv();
        List<String> groups = ranks();
        List<String> sel = sv.worlds().ranks(w, kind);
        Menu m = new Menu(6, (kind.equals("enter") ? "Enter: " : "Sees: ") + w.getName());
        int pg = pager(m, groups.size(), page, n -> openRankWorldList(p, w, kind, n));
        for (int i = 0; i < 45 && pg * 45 + i < groups.size(); i++) {
            String g = groups.get(pg * 45 + i);
            m.set(i, toggle(sel.contains(g), g, kind.equals("enter") ? "This rank may enter the world" : "This rank sees the world in /sv"), e -> {
                sv.worlds().toggleRank(w, kind, g);
                openRankWorldList(p, w, kind, pg);
            });
        }
        m.set(49, item(Material.OAK_DOOR, "Back"), e -> openRankWorld(p, w));
        p.openInventory(m.inv);
    }

    private void openRankGroups(Player p) {
        openRankGroups(p, 0);
    }

    private void openRankGroups(Player p, int page) {
        if (lpMissing(p)) {
            return;
        }
        Menu m = new Menu(6, "Game modes: choose a rank");
        List<String> groups = ranks();
        int pg = pager(m, groups.size(), page, n -> openRankGroups(p, n));
        for (int i = 0; i < 45 && pg * 45 + i < groups.size(); i++) {
            String g = groups.get(pg * 45 + i);
            m.set(i, item(Material.NAME_TAG, g, "Click to choose the game modes"), e -> openRankModes(p, g));
        }
        m.set(49, item(Material.OAK_DOOR, "Back"), e -> openRankMain(p));
        p.openInventory(m.inv);
    }

    private void openRankModes(Player p, String group) {
        Menu m = new Menu(3, "Game modes of " + group);
        for (int i = 0; i < MODES.length; i++) {
            String mode = MODES[i];
            String node = "neptun.gm." + mode;
            boolean on = Lp.has(group, node);
            m.set(10 + i * 2, toggle(on, mode, "Rank " + group + " may use it", "(op in a world may always use all)"), e -> {
                Lp.set(group, node, on ? null : Boolean.TRUE);
                openRankModes(p, group);
            });
        }
        m.set(22, item(Material.OAK_DOOR, "Back"), e -> openRankGroups(p));
        p.openInventory(m.inv);
    }

    /** All LuckPerms calls are in here, so the module also starts without LuckPerms. */
    private static final class Lp {
        static net.luckperms.api.LuckPerms api() {
            return Bukkit.getServicesManager().load(net.luckperms.api.LuckPerms.class);
        }

        static List<String> groups() {
            net.luckperms.api.LuckPerms lp = api();
            Set<String> out = new TreeSet<>();
            if (lp != null) {
                lp.getGroupManager().getLoadedGroups().forEach(g -> out.add(g.getName().toLowerCase(Locale.ROOT)));
            }
            return new ArrayList<>(out);
        }

        static boolean has(String group, String node) {
            net.luckperms.api.LuckPerms lp = api();
            net.luckperms.api.model.group.Group g = lp == null ? null : lp.getGroupManager().getGroup(group);
            return g != null && g.getNodes(net.luckperms.api.node.NodeType.PERMISSION).stream()
                    .anyMatch(n -> n.getKey().equalsIgnoreCase(node) && n.getValue() && !n.hasExpiry());
        }

        static void set(String group, String node, Boolean value) {
            net.luckperms.api.LuckPerms lp = api();
            net.luckperms.api.model.group.Group g = lp == null ? null : lp.getGroupManager().getGroup(group);
            if (g == null) {
                return;
            }
            g.data().clear(net.luckperms.api.node.NodeType.PERMISSION.predicate(n -> n.getKey().equalsIgnoreCase(node) && n.getContexts().isEmpty()));
            if (value != null) {
                g.data().add(net.luckperms.api.node.Node.builder(node).value(value).build());
            }
            lp.getGroupManager().saveGroup(g);
        }
    }
}
