package de.neptun.tools;

import de.neptun.core.CommandPerms;
import de.neptun.core.Module;
import de.neptun.core.NeptunCore;
import de.neptun.perks.NeptunPerks;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.inventory.MenuType;

/** Werkbank-Befehle, /trim, /enchant, /ec mit Rang-Reihen, /tpa, /tpahere, /smelt. */
public final class NeptunTools extends Module implements Listener, TabCompleter {

    private static final List<String> TYPES = List.of("ANVIL", "CRAFT", "SMITHING", "GRINDSTONE", "ENCHANTING", "LOOM",
            "CARTOGRAPHY", "STONECUTTER");
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private static final class Menu implements InventoryHolder {
        final String kind;      // trim-pattern, trim-material, enchant, ec
        String pattern;         // bei trim-material
        UUID owner;             // bei ec
        Inventory inv;

        Menu(String kind) {
            this.kind = kind;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private record Request(UUID from, boolean here, long time) {
    }

    private final Map<UUID, Request> requests = new HashMap<>();
    private final List<Command> stationCommands = new ArrayList<>();

    private static final class StationCommand extends Command {
        private final NeptunTools tools;
        private final String type;

        StationCommand(NeptunTools tools, String name, String type) {
            super(name, "Oeffnet: " + type, "/" + name, List.of());
            this.tools = tools;
            this.type = type;
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            if (sender instanceof Player p && testPermissionSilent(sender)) {
                tools.openStation(p, type);
            }
            return true;
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
            return List.of();
        }
    }

    public NeptunTools(NeptunCore host) {
        super(host, "tools");
    }

    @Override
    public String[] commands() {
        return new String[]{"ntools", "ec", "trim", "enchant", "tpa", "tpahere", "tpaccept", "tpdeny", "smelt"};
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, host());
        // erst nach allen anderen Plugins registrieren, damit unsere Befehle vor Essentials gelten
        Bukkit.getScheduler().runTask(host(), this::registerStations);
    }

    @Override
    public void onReload() {
        reloadConfig();
        registerStations();
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menu m && m.kind.equals("ec")) {
                p.closeInventory();
            }
        }
    }

    // ------------------------------------------------------------------ Werkbank-Befehle

    private void registerStations() {
        Map<String, Command> known = Bukkit.getCommandMap().getKnownCommands();
        for (Command c : stationCommands) {
            known.values().removeIf(x -> x == c);
        }
        stationCommands.clear();
        ConfigurationSection s = getConfig().getConfigurationSection("stations");
        if (s != null) {
            for (String name : s.getKeys(false)) {
                String type = s.getString(name, "").toUpperCase(Locale.ROOT);
                if (!TYPES.contains(type)) {
                    continue;
                }
                String label = name.toLowerCase(Locale.ROOT);
                StationCommand cmd = new StationCommand(this, label, type);
                CommandPerms.markAdmin(label);
                cmd.setPermission(CommandPerms.register(Bukkit.getPluginManager(), label));
                Bukkit.getCommandMap().register("neptun", cmd);
                known.put(label, cmd); // ueberschreibt z.B. Essentials
                stationCommands.add(cmd);
            }
        }
        Bukkit.getOnlinePlayers().forEach(Player::updateCommands);
    }

    public void openStation(Player p, String type) {
        Location loc = p.getLocation();
        switch (type) {
            case "ANVIL" -> p.openInventory(MenuType.ANVIL.builder().location(loc).checkReachable(false).build(p));
            case "CRAFT" -> p.openInventory(MenuType.CRAFTING.builder().location(loc).checkReachable(false).build(p));
            case "SMITHING" -> p.openInventory(MenuType.SMITHING.builder().location(loc).checkReachable(false).build(p));
            case "GRINDSTONE" -> p.openInventory(MenuType.GRINDSTONE.builder().location(loc).checkReachable(false).build(p));
            case "ENCHANTING" -> p.openInventory(MenuType.ENCHANTMENT.builder().location(loc).checkReachable(false).build(p));
            case "LOOM" -> p.openInventory(MenuType.LOOM.builder().location(loc).checkReachable(false).build(p));
            case "CARTOGRAPHY" -> p.openInventory(MenuType.CARTOGRAPHY_TABLE.builder().location(loc).checkReachable(false).build(p));
            case "STONECUTTER" -> p.openInventory(MenuType.STONECUTTER.builder().location(loc).checkReachable(false).build(p));
            default -> {
            }
        }
    }

    // ------------------------------------------------------------------ Befehle

    private void say(CommandSender s, String mm) {
        s.sendMessage(MM.deserialize("<dark_gray>[<white><bold>Neptun</bold><dark_gray>] <white>" + mm));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        if (name.equals("ntools")) {
            return admin(sender, a);
        }
        if (!(sender instanceof Player p)) {
            return true;
        }
        switch (name) {
            case "ec" -> openEc(p);
            case "trim" -> openTrimPatterns(p);
            case "enchant" -> enchantCmd(p, a);
            case "smelt" -> smelt(p, a);
            case "tpa" -> tpRequest(p, a, false);
            case "tpahere" -> tpRequest(p, a, true);
            case "tpaccept" -> tpAnswer(p, true);
            case "tpdeny" -> tpAnswer(p, false);
            default -> {
            }
        }
        return true;
    }

    private boolean admin(CommandSender s, String[] a) {
        if (a.length >= 3 && a[0].equalsIgnoreCase("add")) {
            String type = a[2].toUpperCase(Locale.ROOT);
            if (!TYPES.contains(type)) {
                say(s, "<red>Typ unbekannt. Moeglich: " + String.join(", ", TYPES));
                return true;
            }
            getConfig().set("stations." + a[1].toLowerCase(Locale.ROOT), type);
            saveConfig();
            registerStations();
            say(s, "Befehl <aqua>/" + a[1].toLowerCase(Locale.ROOT) + "</aqua> (" + type + ") angelegt. Recht: neptun.cmd." + a[1].toLowerCase(Locale.ROOT));
        } else if (a.length >= 2 && a[0].equalsIgnoreCase("remove")) {
            getConfig().set("stations." + a[1].toLowerCase(Locale.ROOT), null);
            saveConfig();
            registerStations();
            say(s, "Entfernt.");
        } else if (a.length >= 1 && a[0].equalsIgnoreCase("list")) {
            ConfigurationSection st = getConfig().getConfigurationSection("stations");
            say(s, st == null ? "keine" : String.join(", ", st.getKeys(false)));
        } else if (a.length >= 1 && a[0].equalsIgnoreCase("reload")) {
            onReload();
            say(s, "Neu geladen.");
        } else {
            say(s, "/ntools add <befehl> <typ> | remove <befehl> | list | reload");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        if (c.getName().equalsIgnoreCase("ntools")) {
            if (a.length == 1) {
                return List.of("add", "remove", "list", "reload");
            }
            if (a.length == 3 && a[0].equalsIgnoreCase("add")) {
                return TYPES;
            }
            if (a.length == 2 && a[0].equalsIgnoreCase("remove")) {
                ConfigurationSection st = getConfig().getConfigurationSection("stations");
                return st == null ? List.of() : new ArrayList<>(st.getKeys(false));
            }
        }
        if (c.getName().equalsIgnoreCase("enchant") && a.length == 1) {
            List<String> out = new ArrayList<>();
            for (Enchantment e : Registry.ENCHANTMENT) {
                out.add(e.getKey().getKey());
            }
            return out;
        }
        return null; // Spielernamen fuer tpa & Co.
    }

    // ------------------------------------------------------------------ TPA / TPAHERE

    private void tpRequest(Player p, String[] a, boolean here) {
        if (a.length < 1) {
            say(p, here ? "/tpahere <spieler>" : "/tpa <spieler>");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null || t.equals(p)) {
            say(p, "<red>Spieler nicht gefunden.");
            return;
        }
        requests.put(t.getUniqueId(), new Request(p.getUniqueId(), here, System.currentTimeMillis()));
        say(p, "Anfrage an <aqua>" + t.getName() + "</aqua> gesendet.");
        String text = here ? "<aqua>" + p.getName() + "</aqua> moechte, dass du zu ihm teleportierst."
                : "<aqua>" + p.getName() + "</aqua> moechte sich zu dir teleportieren.";
        t.sendMessage(MM.deserialize("<dark_gray>[<white><bold>Neptun</bold><dark_gray>] <white>" + text + " "
                + "<green><bold><click:run_command:/tpaccept>[Annehmen]</click></bold></green> "
                + "<red><bold><click:run_command:/tpdeny>[Ablehnen]</click></bold></red>"));
    }

    private void tpAnswer(Player p, boolean accept) {
        Request r = requests.remove(p.getUniqueId());
        long ttl = getConfig().getLong("tpa.expire-seconds", 60) * 1000L;
        if (r == null || System.currentTimeMillis() - r.time() > ttl) {
            say(p, "<red>Keine offene Anfrage.");
            return;
        }
        Player from = Bukkit.getPlayer(r.from());
        if (from == null) {
            say(p, "<red>Der Spieler ist nicht mehr online.");
            return;
        }
        if (!accept) {
            say(p, "Anfrage abgelehnt.");
            say(from, "<aqua>" + p.getName() + "</aqua> hat abgelehnt.");
            return;
        }
        // tpahere: der der ANNIMMT kommt zum Anfragenden. tpa: der Anfragende kommt zum Annehmenden.
        Player mover = r.here() ? p : from;
        Player dest = r.here() ? from : p;
        mover.teleportAsync(dest.getLocation());
        say(p, "Teleport angenommen.");
    }

    // ------------------------------------------------------------------ /smelt

    private void smelt(Player p, String[] a) {
        boolean all = a.length > 0 && a[0].equalsIgnoreCase("all");
        ItemStack[] contents = p.getInventory().getStorageContents();
        int done = 0;
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType().isAir()) {
                continue;
            }
            if (!all && !it.equals(p.getInventory().getItemInMainHand())) {
                continue;
            }
            ItemStack result = smeltResult(it);
            if (result == null) {
                continue;
            }
            result.setAmount(Math.min(64, result.getAmount() * it.getAmount()));
            p.getInventory().setItem(i, null);
            p.getInventory().addItem(result).values().forEach(r -> p.getWorld().dropItem(p.getLocation(), r));
            done++;
            if (!all) {
                break;
            }
        }
        say(p, done == 0 ? "<red>Nichts zum Schmelzen." : "Geschmolzen.");
    }

    private ItemStack smeltResult(ItemStack in) {
        java.util.Iterator<Recipe> it = Bukkit.recipeIterator();
        while (it.hasNext()) {
            Recipe r = it.next();
            if (r instanceof FurnaceRecipe fr && fr.getInputChoice().test(in)) {
                return fr.getResult().clone();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ Menue-Helfer

    private static String pretty(String key) {
        StringBuilder sb = new StringBuilder();
        for (String part : key.split("_")) {
            if (!part.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return sb.toString();
    }

    private static ItemStack icon(Material m, String name, NamedTextColor c, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text(name, c).decoration(TextDecoration.ITALIC, false));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            l.add(Component.text(s, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(l);
        meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES);
        it.setItemMeta(meta);
        return it;
    }

    private static String plain(ItemStack it) {
        if (it == null || !it.hasItemMeta() || it.getItemMeta().displayName() == null) {
            return "";
        }
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName());
    }

    // ------------------------------------------------------------------ /trim

    private void openTrimPatterns(Player p) {
        if (!(p.getInventory().getItemInMainHand().getItemMeta() instanceof ArmorMeta)) {
            say(p, "<red>Halte ein Ruestungsteil in der Hand.");
            return;
        }
        Menu m = new Menu("trim-pattern");
        m.inv = Bukkit.createInventory(m, 54, Component.text("Trim: Muster waehlen"));
        int slot = 0;
        for (TrimPattern tp : Registry.TRIM_PATTERN) {
            if (slot >= 53) {
                break;
            }
            String key = tp.getKey().getKey();
            Material mat = Material.matchMaterial(key + "_armor_trim_smithing_template");
            m.inv.setItem(slot++, icon(mat != null ? mat : Material.PAPER, key, NamedTextColor.AQUA, "Klick: Muster waehlen"));
        }
        m.inv.setItem(53, icon(Material.BARRIER, "Trim entfernen", NamedTextColor.RED));
        p.openInventory(m.inv);
    }

    private void openTrimMaterials(Player p, String pattern) {
        Menu m = new Menu("trim-material");
        m.pattern = pattern;
        m.inv = Bukkit.createInventory(m, 27, Component.text("Trim: Material (" + pattern + ")"));
        int slot = 0;
        for (TrimMaterial tm : Registry.TRIM_MATERIAL) {
            if (slot >= 27) {
                break;
            }
            String key = tm.getKey().getKey();
            m.inv.setItem(slot++, icon(materialIcon(key), key, NamedTextColor.GOLD, "Klick: anwenden"));
        }
        p.openInventory(m.inv);
    }

    private static Material materialIcon(String key) {
        return switch (key) {
            case "quartz" -> Material.QUARTZ;
            case "iron" -> Material.IRON_INGOT;
            case "netherite" -> Material.NETHERITE_INGOT;
            case "redstone" -> Material.REDSTONE;
            case "copper" -> Material.COPPER_INGOT;
            case "gold" -> Material.GOLD_INGOT;
            case "emerald" -> Material.EMERALD;
            case "diamond" -> Material.DIAMOND;
            case "lapis" -> Material.LAPIS_LAZULI;
            case "amethyst" -> Material.AMETHYST_SHARD;
            default -> {
                Material mm = Material.matchMaterial(key);
                yield mm != null ? mm : Material.PAPER;
            }
        };
    }

    private void applyTrim(Player p, String pattern, String material) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!(hand.getItemMeta() instanceof ArmorMeta am)) {
            say(p, "<red>Halte ein Ruestungsteil in der Hand.");
            return;
        }
        TrimPattern tp = Registry.TRIM_PATTERN.get(NamespacedKey.minecraft(pattern));
        TrimMaterial tm = Registry.TRIM_MATERIAL.get(NamespacedKey.minecraft(material));
        if (tp == null || tm == null) {
            return;
        }
        am.setTrim(new ArmorTrim(tm, tp));
        hand.setItemMeta(am);
        p.closeInventory();
        say(p, "Trim <aqua>" + pattern + " / " + material + "</aqua> angewendet.");
    }

    // ------------------------------------------------------------------ /enchant

    private void enchantCmd(Player p, String[] a) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            say(p, "<red>Halte ein Item in der Hand.");
            return;
        }
        if (a.length >= 2) {
            Enchantment e = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(a[0].toLowerCase(Locale.ROOT)));
            if (e == null) {
                say(p, "<red>Verzauberung unbekannt.");
                return;
            }
            try {
                setLevel(hand, e, Integer.parseInt(a[1]));
                say(p, "Gesetzt.");
            } catch (NumberFormatException ex) {
                say(p, "<red>Level muss eine Zahl sein.");
            }
            return;
        }
        openEnchantMenu(p);
    }

    private int level(ItemStack it, Enchantment e) {
        if (it.getItemMeta() instanceof EnchantmentStorageMeta sm) {
            return sm.getStoredEnchantLevel(e);
        }
        return it.getEnchantmentLevel(e);
    }

    private void setLevel(ItemStack it, Enchantment e, int lvl) {
        int max = Math.min(255, getConfig().getInt("enchant.max-level", 10));
        lvl = Math.max(0, Math.min(max, lvl));
        if (it.getType() == Material.BOOK) {
            it.setType(Material.ENCHANTED_BOOK);
        }
        if (it.getItemMeta() instanceof EnchantmentStorageMeta sm) {
            if (lvl == 0) {
                sm.removeStoredEnchant(e);
            } else {
                sm.addStoredEnchant(e, lvl, true);
            }
            it.setItemMeta(sm);
        } else if (lvl == 0) {
            it.removeEnchantment(e);
        } else {
            it.addUnsafeEnchantment(e, lvl);
        }
    }

    private void openEnchantMenu(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        Menu m = new Menu("enchant");
        m.inv = Bukkit.createInventory(m, 54, Component.text("Enchant"));
        int slot = 0;
        for (Enchantment e : Registry.ENCHANTMENT) {
            if (slot >= 45) {
                break;
            }
            int lvl = level(hand, e);
            ItemStack ic = icon(Material.ENCHANTED_BOOK, e.getKey().getKey(), lvl > 0 ? NamedTextColor.GREEN : NamedTextColor.GRAY,
                    "Level: " + lvl, "Links +1, Rechts -1, Shift 5er");
            m.inv.setItem(slot++, ic);
        }
        m.inv.setItem(49, icon(Material.BARRIER, "Alle entfernen", NamedTextColor.RED));
        p.openInventory(m.inv);
    }

    // ------------------------------------------------------------------ Enderchest mit Rang-Reihen

    private File ecFile(UUID id) {
        File dir = new File(getDataFolder(), "ec");
        dir.mkdirs();
        return new File(dir, id + ".yml");
    }

    @SuppressWarnings("unchecked")
    private void openEc(Player p) {
        File f = ecFile(p.getUniqueId());
        ItemStack[] items;
        if (f.exists()) {
            List<?> raw = YamlConfiguration.loadConfiguration(f).getList("items", new ArrayList<>());
            items = raw.toArray(new ItemStack[0]);
        } else {
            items = p.getEnderChest().getContents(); // einmalig: Vanilla-Inhalt uebernehmen
            p.getEnderChest().clear();
        }
        int rows = Math.max(1, Math.min(6, NeptunPerks.get(p, "enderchest-rows", 3)));
        int used = 0;
        for (int i = 0; i < items.length; i++) {
            if (items[i] != null && !items[i].getType().isAir()) {
                used = i + 1;
            }
        }
        rows = Math.max(rows, Math.min(6, (used + 8) / 9)); // nie Items verlieren
        Menu m = new Menu("ec");
        m.owner = p.getUniqueId();
        m.inv = Bukkit.createInventory(m, rows * 9, Component.text("Enderchest (" + rows + " Reihen)"));
        for (int i = 0; i < items.length && i < rows * 9; i++) {
            m.inv.setItem(i, items[i]);
        }
        p.openInventory(m.inv);
    }

    private void saveEc(Menu m) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("items", Arrays.asList(m.inv.getContents()));
        try {
            y.save(ecFile(m.owner));
        } catch (IOException ex) {
            getLogger().warning("Enderchest konnte nicht gespeichert werden: " + ex.getMessage());
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof Menu m && m.kind.equals("ec")) {
            saveEc(m);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (e.getPlayer().getOpenInventory().getTopInventory().getHolder() instanceof Menu m && m.kind.equals("ec")) {
            saveEc(m);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEcBlock(PlayerInteractEvent e) {
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null
                && e.getClickedBlock().getType() == Material.ENDER_CHEST
                && getConfig().getBoolean("enderchest.override-block", true)
                && !e.getPlayer().isSneaking()) {
            e.setCancelled(true);
            openEc(e.getPlayer());
        }
    }

    // ------------------------------------------------------------------ Klicks

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu m) || m.kind.equals("ec")) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        ItemStack it = e.getCurrentItem();
        if (it == null || !it.hasItemMeta()) {
            return;
        }
        String name = plain(it);
        switch (m.kind) {
            case "trim-pattern" -> {
                if (name.equals("Trim entfernen")) {
                    ItemStack hand = p.getInventory().getItemInMainHand();
                    if (hand.getItemMeta() instanceof ArmorMeta am) {
                        am.setTrim(null);
                        hand.setItemMeta(am);
                    }
                    p.closeInventory();
                } else {
                    openTrimMaterials(p, name);
                }
            }
            case "trim-material" -> applyTrim(p, m.pattern, name);
            case "enchant" -> {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) {
                    p.closeInventory();
                    return;
                }
                if (name.equals("Alle entfernen")) {
                    for (Enchantment en : Registry.ENCHANTMENT) {
                        setLevel(hand, en, 0);
                    }
                } else {
                    Enchantment en = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(name));
                    if (en == null) {
                        return;
                    }
                    int step = e.isShiftClick() ? 5 : 1;
                    setLevel(hand, en, level(hand, en) + (e.isRightClick() ? -step : step));
                }
                openEnchantMenu(p);
            }
            default -> {
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu m && !m.kind.equals("ec")) {
            e.setCancelled(true);
        }
    }
}
