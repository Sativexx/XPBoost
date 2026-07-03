package com.sativexx.xpboost.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a raw string from config.yml into something that can actually be sent to a player.
 * Three color formats are supported and can be freely mixed in the same string:
 *
 *  - Legacy "&" codes ("&a", "&l", ...) - what this plugin originally supported.
 *  - Hex codes ("&#ff00ff") - a common extension of the legacy format.
 *  - Full MiniMessage tags, including gradients ("<gradient:#ff0000:#00ff00>text</gradient>").
 *
 * Legacy/hex codes are translated into their MiniMessage tag equivalents first, then the whole
 * string is parsed as MiniMessage. Placeholders (%multiplier%, %player%, etc.) are substituted
 * - with their values escaped - before any of that, so a placeholder's value (e.g. a player's
 * name) can never be interpreted as a tag and inject formatting it shouldn't have.
 */
public final class MessageUtil {

    private MessageUtil() {
    }

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    /** legacy "&x" code -> MiniMessage tag name */
    private static final Map<Character, String> LEGACY_TAGS = new LinkedHashMap<>();
    static {
        LEGACY_TAGS.put('0', "black");
        LEGACY_TAGS.put('1', "dark_blue");
        LEGACY_TAGS.put('2', "dark_green");
        LEGACY_TAGS.put('3', "dark_aqua");
        LEGACY_TAGS.put('4', "dark_red");
        LEGACY_TAGS.put('5', "dark_purple");
        LEGACY_TAGS.put('6', "gold");
        LEGACY_TAGS.put('7', "gray");
        LEGACY_TAGS.put('8', "dark_gray");
        LEGACY_TAGS.put('9', "blue");
        LEGACY_TAGS.put('a', "green");
        LEGACY_TAGS.put('b', "aqua");
        LEGACY_TAGS.put('c', "red");
        LEGACY_TAGS.put('d', "light_purple");
        LEGACY_TAGS.put('e', "yellow");
        LEGACY_TAGS.put('f', "white");
        LEGACY_TAGS.put('k', "obfuscated");
        LEGACY_TAGS.put('l', "bold");
        LEGACY_TAGS.put('m', "strikethrough");
        LEGACY_TAGS.put('n', "underlined");
        LEGACY_TAGS.put('o', "italic");
        LEGACY_TAGS.put('r', "reset");
    }

    private static final Pattern HEX_PATTERN = Pattern.compile("^&#([A-Fa-f0-9]{6})");

    /**
     * Converts legacy "&" codes (including "&#rrggbb" hex) into their MiniMessage tag
     * equivalents, leaving any existing MiniMessage tags (like <gradient:...>) untouched.
     */
    public static String legacyToMiniMessage(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < input.length()) {
            char c = input.charAt(i);
            if (c == '&' && i + 1 < input.length()) {
                if (input.length() - i >= 8) {
                    Matcher hexMatch = HEX_PATTERN.matcher(input.substring(i, i + 8));
                    if (hexMatch.find()) {
                        sb.append("<color:#").append(hexMatch.group(1)).append('>');
                        i += 8;
                        continue;
                    }
                }
                String tag = LEGACY_TAGS.get(Character.toLowerCase(input.charAt(i + 1)));
                if (tag != null) {
                    sb.append('<').append(tag).append('>');
                    i += 2;
                    continue;
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    /** Substitutes %key% -> value (escaped) for each entry, then parses legacy/hex/MiniMessage. */
    public static Component parse(String raw, Map<String, String> placeholders) {
        String result = raw == null ? "" : raw;

        if (placeholders != null) {
            for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                String safeValue = MINI_MESSAGE.escapeTags(String.valueOf(entry.getValue()));
                result = result.replace("%" + entry.getKey() + "%", safeValue);
            }
        }

        return MINI_MESSAGE.deserialize(legacyToMiniMessage(result));
    }

    public static Component parse(String raw) {
        return parse(raw, Map.of());
    }
}