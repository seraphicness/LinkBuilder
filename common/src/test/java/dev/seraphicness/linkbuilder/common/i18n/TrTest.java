package dev.seraphicness.linkbuilder.common.i18n;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TrTest {

    private static final Map<String, String> EN = Map.of("done", "{0} done: {1:,d} blocks{2}", "fill", "Fill", "r", "r={0:.1f} {1}");

    private static String en(String s) {
        return Tr.render(s, k -> EN.getOrDefault(k, k));
    }

    @Test
    void nestedAndJoined() {
        assertEquals("§a> Fill done: 1,234 blocks! <", en("§a> " + Tr.t("done", Tr.t("fill"), 1234, "!") + " <"));
        assertEquals("Fill 3 done: x blocks", en(Tr.t("done", Tr.t("fill") + " 3", "x", "")));
    }

    @Test
    void numbersAndUnknown() {
        assertEquals("r=2.5 null", en(Tr.t("r", 2.46, null)));
        assertEquals("nope", en(Tr.t("nope", 1)));
        assertEquals("plain {0}", en("plain {0}"));
    }

    @Test
    void brokenInputDoesNotFail() {
        assertEquals("Fill", en("\u0001fill"));
        assertEquals("aFillb", en("a\u0001fill\u0003\u0003\u0002b"));
        en("\u0001".repeat(100_000));
    }
}
