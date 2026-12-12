package de.neptun.perks;

import de.neptun.core.Module;
import de.neptun.core.NeptunCore;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

/** Rang-Perks: ein Wert pro Rang fuer Homes, Clan-Slots, AH-Slots, Enderchest-Reihen ... frei erweiterbar. */
public final class NeptunPerks extends Module implements Listener, TabCompleter {

    private static final class Holder implements InventoryHolder {
        final String perk; // null = Hauptmenue
        Inventory inv;

        Holder(String perk) {
            this.perk = perk;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public NeptunPerks(NeptunCore host) {
        super(host, "perks");
    }

    @Override
    public String[] commands() {
        return new String[]{"nperks"};
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, host());
    }

    // ------------------------------------------------------------------ API

    /** Hoechster Wert der Raenge des Spielers fuer diesen Perk, sonst "default", sonst def. */
    public static int get(Player p, String perk, int def) {
        Plugin host = Bukkit.getPluginManager().getPlugin("NeptunCore");
        if (host instanceof NeptunCore core && host.isEnabled() && core.module("perks") instanceof NeptunPerks np) {
            return np.value(p, perk, def);
        }
        return def;
    }

    public int value(Player p, String perk, int def) {
        ConfigurationSection s = getConfig().getConfigurationSection("perks." + perk);
        if (s == null) {
            return def;
        }
        int best = s.getInt("default", def);
        for (String rank : s.getKeys(false)) {
            if (rank.equals("default")) {
                continue;
            }
            if (p.hasPermission("group." + rank) || p.hasPermission("neptun.rank." + rank)) {
                best = Math.max(best, s.getInt(rank));
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ Befehl

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (!sender.hasPermission("neptun.perks.admin")) {
            return true;
        }
        if (a.length >= 2 && a[0].equalsIgnoreCase("add")) {
            String perk = a[1].toLowerCase(Locale.ROOT);
            if (!getConfig().contains("perks." + perk + ".default")) {
                getConfig().set("perks." + perk + ".default", 1);
                saveConfig();
            }
            sender.sendMessage("Perk " + perk + " angelegt. Werte im Menue /nperks einstellen.");
            return true;
        }
        if (a.length >= 4 && a[0].equalsIgnoreCase("set")) {
            try {
                getConfig().set("perks." + a[1].toLowerCase(Locale.ROOT) + "." + a[2].toLowerCase(Locale.ROOT), Integer.parseInt(a[3]));
                saveConfig();
                sender.sendMessage("Gespeichert.");
            } catch (NumberFormatException ex) {
                sender.sendMessage("Wert muss eine Zahl sein.");
            }
            return true;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            sender.sendMessage("Perks neu geladen.");
            return true;
        }
        if (sender instanceof Player p) {
            openMain(p);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        if (a.length == 1) {
            return List.of("add", "set", "reload");
        }
        ConfigurationSection perks = getConfig().getConfigurationSection("perks");
        if (a.length == 2 && perks != null && a[0].equalsIgnoreCase("set")) {
            return new ArrayList<>(perks.getKeys(false));
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("set")) {
            List<String> r = new ArrayList<>(getConfig().getStringList("rank-order"));
            r.add("default");
            return r;
        }
        return List.of();
    }

    // ------------------------------------------------------------------ Menue

    private static ItemStack icon(Material m, String name, NamedTextColor color, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text(name, color).decoration(TextDecoration.ITALIC, false));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            l.add(Component.text(s, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(l);
        it.setItemMeta(meta);
        return it;
    }

    private void openMain(Player p) {
        Holder h = new Holder(null);
        h.inv = Bukkit.createInventory(h, 54, Component.text("Rang-Perks"));
        ConfigurationSection perks = getConfig().getConfigurationSection("perks");
        int slot = 0;
        if (perks != null) {
            for (String k : perks.getKeys(false)) {
                if (slot >= 54) {
                    break;
                }
                h.inv.setItem(slot++, icon(Material.NETHER_STAR, k, NamedTextColor.AQUA, "Klick: Werte pro Rang"));
            }
        }
        p.openInventory(h.inv);
    }

    private void openPerk(Player p, String perk) {
        Holder h = new Holder(perk);
        h.inv = Bukkit.createInventory(h, 27, Component.text("Perk: " + perk));
        List<String> ranks = new ArrayList<>();
        ranks.add("default");
        ranks.addAll(getConfig().getStringList("rank-order"));
        int slot = 0;
        for (String r : ranks) {
            if (slot >= 26) {
                break;
            }
            int v = getConfig().getInt("perks." + perk + "." + r, -1);
            h.inv.setItem(slot++, icon(Material.PAPER, r, NamedTextColor.YELLOW,
                    "Wert: " + (v < 0 ? "-" : String.valueOf(v)),
                    "Links +1 / Rechts -1", "Shift: 5er-Schritte"));
        }
        h.inv.setItem(26, icon(Material.ARROW, "Zurueck", NamedTextColor.WHITE));
        p.openInventory(h.inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()
                || !p.hasPermission("neptun.perks.admin")) {
            return;
        }
        ItemStack it = e.getCurrentItem();
        if (it == null || !it.hasItemMeta()) {
            return;
        }
        String name = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(it.getItemMeta().displayName());
        if (h.perk == null) {
            openPerk(p, name);
            return;
        }
        if (name.equals("Zurueck")) {
            openMain(p);
            return;
        }
        int step = e.isShiftClick() ? 5 : 1;
        int delta = e.isRightClick() ? -step : step;
        String path = "perks." + h.perk + "." + name;
        int cur = getConfig().getInt(path, 0);
        getConfig().set(path, Math.max(0, cur + delta));
        saveConfig();
        openPerk(p, h.perk);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }
}
