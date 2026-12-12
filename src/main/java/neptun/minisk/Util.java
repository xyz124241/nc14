package de.neptun.minisk;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.TextComponent.Builder;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

public final class Util {
   private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder().character('&').hexColors().build();
   private static final Pattern ANGLE_HEX = Pattern.compile("<#([0-9a-fA-F]{6})>");
   private static final Pattern URL = Pattern.compile("https?://\\S+");

   private Util() {
   }

   public static Component color(String s) {
      s = s.replace('\u00a7', '&');
      s = ANGLE_HEX.matcher(s).replaceAll("&#$1");
      return LEGACY.deserialize(s);
   }

   public static Component chat(String s) {
      return color(s)
         .replaceText(
            (TextReplacementConfig)TextReplacementConfig.builder()
               .match(URL)
               .replacement((m, b) -> ((Builder)b.clickEvent(ClickEvent.openUrl(m.group()))).hoverEvent(HoverEvent.showText(Component.text("Click to open"))))
               .build()
         );
   }

   private static final Pattern MINI_TAG = Pattern.compile("<(/?)(#[0-9a-fA-F]{6}|[a-zA-Z_]+)(:[^<>]*)?>");
   private static final String LEGACY_CODES = "0123456789abcdefklmnor";
   private static final String[] LEGACY_TAGS = {
      "<black>", "<dark_blue>", "<dark_green>", "<dark_aqua>", "<dark_red>", "<dark_purple>", "<gold>", "<gray>",
      "<dark_gray>", "<blue>", "<green>", "<aqua>", "<red>", "<light_purple>", "<yellow>", "<white>",
      "<obfuscated>", "<bold>", "<strikethrough>", "<underlined>", "<italic>", "<reset>"
   };

   /** &-Farben (auch &#RRGGBB) in MiniMessage-Tags umwandeln, damit beides gemischt werden kann. */
   public static String legacyToMini(String s) {
      s = s.replace('\u00a7', '&').replaceAll("&#([0-9a-fA-F]{6})", "<#$1>");
      StringBuilder out = new StringBuilder();
      for (int i = 0; i < s.length(); i++) {
         char c = s.charAt(i);
         if (c == '&' && i + 1 < s.length() && LEGACY_CODES.indexOf(Character.toLowerCase(s.charAt(i + 1))) >= 0) {
            out.append(LEGACY_TAGS[LEGACY_CODES.indexOf(Character.toLowerCase(s.charAt(i + 1)))]);
            i++;
         } else {
            out.append(c);
         }
      }
      return out.toString();
   }

   /** Text mit MiniMessage (Gradient, click, hover ...). force=true: immer MiniMessage ("send formatted"). */
   public static Component rich(String text, boolean force) {
      if (force || MINI_TAG.matcher(text).find()) {
         try {
            return MiniMessage.miniMessage().deserialize(legacyToMini(text));
         } catch (RuntimeException ignored) {
            // faellt auf normalen Text zurueck
         }
      }
      return chat(text);
   }

   public static Component link(String label, String url) {
      if (!url.startsWith("http://") && !url.startsWith("https://")) {
         url = "https://" + url;
      }

      return color(label).clickEvent(ClickEvent.openUrl(url)).hoverEvent(HoverEvent.showText(Component.text(url)));
   }

   public static Component noItalic(Component c) {
      return c.decoration(TextDecoration.ITALIC, false);
   }

   public static String unquote(String s) {
      s = s.trim();
      return s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"") ? s.substring(1, s.length() - 1) : s;
   }

   public static List<String> tokens(String s) {
      List<String> out = new ArrayList<>();
      StringBuilder cur = new StringBuilder();
      boolean q = false;
      boolean had = false;

      for (char c : s.toCharArray()) {
         if (c == '"') {
            q = !q;
            had = true;
         } else if (c == ' ' && !q) {
            if (cur.length() > 0 || had) {
               out.add(cur.toString());
            }

            cur.setLength(0);
            had = false;
         } else {
            cur.append(c);
         }
      }

      if (cur.length() > 0 || had) {
         out.add(cur.toString());
      }

      return out;
   }

   public static List<Node> parse(Path file) throws IOException {
      List<Node> roots = new ArrayList<>();
      List<Node> stack = new ArrayList<>();
      List<Integer> indents = new ArrayList<>();

      for (String raw : Files.readAllLines(file)) {
         String line = raw.replace("\t", "    ");
         String trimmed = line.trim();
         if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
            int indent = line.length() - line.stripLeading().length();

            while (!indents.isEmpty() && indents.get(indents.size() - 1) >= indent) {
               indents.remove(indents.size() - 1);
               stack.remove(stack.size() - 1);
            }

            Node n = new Node(trimmed);
            if (stack.isEmpty()) {
               roots.add(n);
            } else {
               stack.get(stack.size() - 1).kids.add(n);
            }

            stack.add(n);
            indents.add(indent);
         }
      }

      return roots;
   }
}
