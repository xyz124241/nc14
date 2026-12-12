package de.neptun.core;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.PluginCommand;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;

/**
 * Befehl = Berechtigung. Jeder NeptunCore-Befehl /x braucht genau eine Berechtigung: neptun.cmd.x
 * (neptun.cmd.* = alle). Normale Befehle sind fuer alle an, Admin-Befehle nur fuer OPs.
 * Wer neptun.cmd.x nicht hat, sieht den Befehl auch nicht in der Befehlsliste/Vorschau.
 * Die alten Rechte (neptun.warn, pvp.admin ...) sind Kinder davon: wer neptun.cmd.warn hat, hat automatisch neptun.warn.
 * Game-Mode-Befehle nutzen direkt neptun.gm.<modus> (wird in /nrank pro Rang gesetzt).
 */
public final class CommandPerms {

    /** Admin-Befehl -> alte Berechtigungen, die mit dem Befehlsrecht mitkommen (leer = keine). */
    private static final Map<String, String[]> ADMIN = new LinkedHashMap<>();
    /** Befehl -> direkt dieses Recht benutzen (Rang-Menue /nrank setzt es). */
    private static final Map<String, String> DIRECT = Map.of(
            "survival", "neptun.gm.survival", "creative", "neptun.gm.creative",
            "spec", "neptun.gm.spectator", "adventure", "neptun.gm.adventure");

    static {
        ADMIN.put("nworld", new String[]{"neptun.admin"});
        ADMIN.put("neptun", new String[]{"neptun.admin"});
        ADMIN.put("setspawn", new String[]{"neptun.setspawn"});
        ADMIN.put("setlobby", new String[]{"simpleverse.admin"});
        ADMIN.put("minisk", new String[]{"minisk.admin"});
        ADMIN.put("ncw", new String[]{"ncw.admin"});
        ADMIN.put("nm", new String[]{"neptunemessages.use"});
        ADMIN.put("naccess", new String[]{"neptunaccess.admin"});
        ADMIN.put("book", new String[]{"neptunbook.admin"});
        ADMIN.put("nchat", new String[]{"neptunchat.admin"});
        ADMIN.put("ncrates", new String[]{"neptuncrates.admin"});
        ADMIN.put("nguard", new String[]{"neptunguard.admin"});
        ADMIN.put("nguardregion", new String[]{"neptunguard.admin"});
        ADMIN.put("death", new String[]{"neptunguard.admin"});
        ADMIN.put("ntab", new String[]{"neptuntab.admin"});
        ADMIN.put("neptunworth", new String[]{"neptunworth.admin"});
        ADMIN.put("np", new String[0]);
        ADMIN.put("koth", new String[]{"koth.admin"});
        ADMIN.put("tempmute", new String[]{"neptun.tempmute"});
        ADMIN.put("unmute", new String[]{"neptun.tempmute"});
        ADMIN.put("tp2", new String[]{"neptun.tp2"});
        ADMIN.put("warn", new String[]{"neptun.warn"});
        ADMIN.put("lock", new String[]{"neptun.lock"});
        ADMIN.put("unlock", new String[]{"neptun.lock"});
        ADMIN.put("nop", new String[]{"neptun.staff.admin"});
        ADMIN.put("nrank", new String[]{"neptun.staff.admin"});
        ADMIN.put("ncombat", new String[]{"neptun.combat.admin"});
        ADMIN.put("pvpadmin", new String[]{"pvp.admin"});
        ADMIN.put("admin-kitman-kitroom", new String[]{"pvp.admin"});
        ADMIN.put("nperks", new String[]{"neptun.perks.admin"});
        ADMIN.put("ntools", new String[]{"neptun.tools.admin"});
        ADMIN.put("anvil", new String[0]);
        ADMIN.put("craft", new String[0]);
        ADMIN.put("smithing", new String[0]);
        ADMIN.put("grindstone", new String[0]);
        ADMIN.put("enchanter", new String[0]);
        ADMIN.put("loom", new String[0]);
        ADMIN.put("cartography", new String[0]);
        ADMIN.put("stonecutter", new String[0]);
        ADMIN.put("smelt", new String[0]);
        ADMIN.put("trim", new String[0]);
        ADMIN.put("enchant", new String[0]);
    }

    private CommandPerms() {
    }

    public static void markAdmin(String command) {
        ADMIN.putIfAbsent(command.toLowerCase(Locale.ROOT), new String[0]);
    }

    public static boolean isAdmin(String command) {
        return ADMIN.containsKey(command.toLowerCase(Locale.ROOT));
    }

    /** Setzt fuer jeden Befehl die einheitliche Berechtigung. Aufruf nach dem Start aller Module. */
    public static void apply(NeptunCore core, Collection<String> names) {
        PluginManager pm = Bukkit.getPluginManager();
        Map<String, Boolean> all = new LinkedHashMap<>();
        for (String name : names) {
            PluginCommand pc = core.getCommand(name);
            if (pc != null) {
                String node = register(pm, name);
                pc.setPermission(node);
                all.put(node, true);
            }
        }
        Permission wildcard = pm.getPermission("neptun.cmd.*");
        if (wildcard != null) {
            pm.removePermission(wildcard);
        }
        for (String s : ADMIN.keySet()) {
            all.put("neptun.cmd." + s, true);
        }
        pm.addPermission(new Permission("neptun.cmd.*", "Alle NeptunCore-Befehle", PermissionDefault.OP, all));
    }

    /** Fuer dynamische Befehle (z.B. Tools): legt das Recht an und gibt es zurueck. */
    public static String register(PluginManager pm, String name) {
        name = name.toLowerCase(Locale.ROOT);
        String direct = DIRECT.get(name);
        if (direct != null) {
            if (pm.getPermission(direct) == null) {
                pm.addPermission(new Permission(direct, PermissionDefault.OP));
            }
            return direct;
        }
        String node = "neptun.cmd." + name;
        Permission old = pm.getPermission(node);
        if (old != null) {
            pm.removePermission(old);
        }
        boolean admin = ADMIN.containsKey(name);
        Map<String, Boolean> children = new LinkedHashMap<>();
        if (admin) {
            for (String legacy : ADMIN.get(name)) {
                children.put(legacy, true);
            }
        }
        pm.addPermission(new Permission(node, "Befehl /" + name, admin ? PermissionDefault.OP : PermissionDefault.TRUE, children));
        return node;
    }

    public static void applyTo(Command c) {
        c.setPermission(register(Bukkit.getPluginManager(), c.getName()));
    }
}
