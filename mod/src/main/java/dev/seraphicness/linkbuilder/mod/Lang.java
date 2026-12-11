package dev.seraphicness.linkbuilder.mod;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import net.minecraft.locale.Language;

/** Texts of the mod in the game's language ({@code assets/linkbuilder/lang}; resource packs can change them). */
public final class Lang {

    private Lang() {
    }

    public static String t(String key, Object... args) {
        return render(Tr.t(key, args));
    }

    /** For texts packed earlier with {@link Tr#t}, such as enum names and messages of the common code. */
    public static String render(String text) {
        Language lang = Language.getInstance();
        return Tr.render(text, key -> lang.getOrDefault("linkbuilder." + key, key));
    }

    /** Name of a choice such as {@code height_raise} or {@code CATMULL_ROM}; unknown ones stay readable. */
    public static String option(Object id) {
        String k = id.toString().toLowerCase(java.util.Locale.ROOT), t = t("opt." + k);
        return t.startsWith("opt.") ? k.replace('_', ' ') : t;
    }
}
