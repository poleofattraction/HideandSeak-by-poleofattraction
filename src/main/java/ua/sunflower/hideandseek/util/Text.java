package ua.sunflower.hideandseek.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Розбір текстів із конфігурації. Підтримує MiniMessage, класичні коди &amp;a / §a та HEX у вигляді &amp;#RRGGBB.
 */
public final class Text {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final Pattern LEGACY = Pattern.compile("[&§](#[0-9a-fA-F]{6}|[0-9a-fk-orA-FK-OR])");

    private Text() {
    }

    public static Component parse(String input) {
        if (input == null || input.isEmpty()) {
            return Component.empty();
        }
        return MM.deserialize(legacyToMini(input));
    }

    /** Те саме, що parse, але без курсиву за замовчуванням (для назв і опису предметів). */
    public static Component item(String input) {
        return parse(input).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    public static String legacyToMini(String s) {
        if (s.indexOf('&') < 0 && s.indexOf('§') < 0) {
            return s;
        }
        Matcher m = LEGACY.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String code = m.group(1);
            String rep;
            if (code.startsWith("#")) {
                rep = "<reset><" + code + ">";
            } else {
                rep = switch (Character.toLowerCase(code.charAt(0))) {
                    case '0' -> "<reset><black>";
                    case '1' -> "<reset><dark_blue>";
                    case '2' -> "<reset><dark_green>";
                    case '3' -> "<reset><dark_aqua>";
                    case '4' -> "<reset><dark_red>";
                    case '5' -> "<reset><dark_purple>";
                    case '6' -> "<reset><gold>";
                    case '7' -> "<reset><gray>";
                    case '8' -> "<reset><dark_gray>";
                    case '9' -> "<reset><blue>";
                    case 'a' -> "<reset><green>";
                    case 'b' -> "<reset><aqua>";
                    case 'c' -> "<reset><red>";
                    case 'd' -> "<reset><light_purple>";
                    case 'e' -> "<reset><yellow>";
                    case 'f' -> "<reset><white>";
                    case 'k' -> "<obfuscated>";
                    case 'l' -> "<bold>";
                    case 'm' -> "<strikethrough>";
                    case 'n' -> "<underlined>";
                    case 'o' -> "<italic>";
                    default -> "<reset>";
                };
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Підставляє {key} -> value; kv — пари ключ/значення. */
    public static String apply(String s, String... kv) {
        if (s == null) {
            return "";
        }
        for (int i = 0; i + 1 < kv.length; i += 2) {
            s = s.replace("{" + kv[i] + "}", kv[i + 1] == null ? "" : kv[i + 1]);
        }
        return s;
    }

    public static String formatTime(int totalSeconds) {
        if (totalSeconds < 0) {
            totalSeconds = 0;
        }
        return String.format("%02d:%02d", totalSeconds / 60, totalSeconds % 60);
    }
}
