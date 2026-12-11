package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.Lab;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Button;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Check;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Tool;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Blocks by colour, and rows of blocks that lead from one colour to another. The same in the editor and in the game. */
final class ColorPanel {

    private static int rgb = 0x7F8FA6, flags = BlockList.FULL;
    private static final List<String> INPUT = new ArrayList<>(List.of("minecraft:white_concrete", "minecraft:black_concrete"));
    private static int steps = 9;
    /** Which of the best matches each step shows. */
    private static int[] which = new int[0];

    private ColorPanel() {
    }

    /** The block looked at, for the eye dropper. */
    private static String aimed() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.player.pick(64, 1f, false) instanceof net.minecraft.world.phys.BlockHitResult h) || h.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) {
            return null;
        }
        return BlockList.shown(mc.level.getBlockState(h.getBlockPos()));
    }

    private static void take(String state) {
        int c = state == null ? -1 : BlockList.color(state);
        if (c >= 0) {
            rgb = c;
        }
    }

    private static void filters(Ui ui) {
        Check[] all = new Check[4];
        String[] names = { "full", "solid", "opaque", "same" };
        for (int i = 0; i < 4; i++) {
            int bit = 1 << i;
            all[i] = new Check(Lang.t("color." + names[i]), (flags & bit) != 0, v -> flags ^= bit);
        }
        ui.checks(all);
    }

    /** F, S, O and T switch the filters, as in Axiom. */
    static boolean key(int typed) {
        int i = "FSOT".indexOf(typed);
        if (i >= 0 && typed > 0) {
            flags ^= 1 << i;
        }
        return i >= 0 && typed > 0;
    }

    /** @param choose what a click on a block does */
    static void colors(Ui ui, int height, Consumer<String> choose) {
        ui.slots(1, 40, (i, cx, cy, size, hot) -> {
            ui.rect(cx + 2, cy + 2, size - 4, size - 4, rgb | 0xFF000000);
            if (hot) {
                ui.tip(Lang.t("color.drop"));
            }
            String drop = ui.dropped(cx, cy, size, size);
            if (drop != null) {
                take(drop);
            }
        });
        Minecraft mc = Minecraft.getInstance();
        ui.buttons(Button.of(Lang.t("color.from_hand"), () -> take(BlockList.placedBy(mc.player.getMainHandItem()))), Button.of(Lang.t("color.from_world"), () -> take(aimed())));
        ui.picker("pick", rgb, v -> rgb = v);
        filters(ui);
        blocks(ui, "near", BlockList.near(rgb, flags), height, choose);
    }

    static void blocks(Ui ui, String id, List<BlockList.Cell> cells, int height, Consumer<String> choose) {
        int hit = ui.grid(id, cells.size(), 38, height, (i, cx, cy, size, hot) -> {
            BlockList.Cell c = cells.get(i);
            if (hot) {
                ui.rect(cx, cy, size, size, Ui.HOVER);
                ui.tip(c.name() + "\n" + c.value());
            }
            if (ui.visible(cx, cy, size, size)) {
                BlockList.draw(ui, c.value(), cx + size / 2, cy + size / 2, 32);
            }
        }, i -> cells.get(i).value(), null);
        if (hit >= 0) {
            choose.accept(cells.get(hit).value());
        }
    }

    // ------------------------------------------------------------------ gradient

    /** The blocks of the row, one for each step. */
    static List<String> row() {
        List<Lab> ends = INPUT.stream().map(BlockList::color).filter(c -> c >= 0).map(Lab::of).toList();
        if (ends.isEmpty()) {
            return List.of();
        }
        if (which.length != steps) {
            which = Arrays.copyOf(which, steps);
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < steps; i++) {
            double at = steps == 1 ? 0 : (double) i / (steps - 1) * (ends.size() - 1);
            int a = Math.min((int) at, ends.size() - 1), b = Math.min(a + 1, ends.size() - 1);
            List<BlockList.Cell> best = BlockList.near(ends.get(a).mix(ends.get(b), at - a).rgb(), flags);
            if (!best.isEmpty()) {
                out.add(best.get(Math.floorMod(which[i], best.size())).value());
            }
        }
        return out;
    }

    static void gradient(Ui ui, boolean editor) {
        ClientState s = ClientState.get();
        ui.note(Lang.t("gradient.input"));
        BlockList.slots(ui, "gin", String.join(",", INPUT), v -> {
            INPUT.clear();
            BlockList.entries(v).forEach(e -> INPUT.add(e.state()));
            Arrays.fill(which, 0);
        });
        Minecraft mc = Minecraft.getInstance();
        ui.buttons(Button.of(Lang.t("gradient.add_hand"), () -> add(BlockList.placedBy(mc.player.getMainHandItem()))), Button.of(Lang.t("gradient.add_world"), () -> add(aimed())),
                Button.of(Lang.t("gradient.swap"), () -> java.util.Collections.reverse(INPUT)));
        ui.number("gsteps", Lang.t("gradient.steps"), steps, 1, 2, 32, v -> steps = Math.clamp((int) v, 2, 64));
        filters(ui);
        ui.note(Lang.t("gradient.output"));
        List<String> row = row();
        int hit = ui.slots(row.size(), 38, (i, cx, cy, size, hot) -> {
            BlockList.draw(ui, row.get(i), cx + size / 2, cy + size / 2, 32);
            if (hot) {
                ui.tip(BlockList.name(row.get(i)) + "\n" + Lang.t("gradient.slot"));
            }
            if (ui.rightClick(cx, cy, size, size)) {
                which[i]--;
            }
        });
        if (hit >= 0) {
            which[hit]++;
        }
        String pattern = String.join(",", row);
        ui.buttons(Button.of(Lang.t("gradient.to_hotbar"), () -> give(row)), Button.of(Lang.t("gradient.to_pattern"), () -> s.pattern = pattern),
                Button.of(Lang.t("gradient.to_brush"), () -> {
                    s.pattern = pattern;
                    s.tool = Tool.BRUSH;
                    s.brushAction = "gradient";
                    open(editor);
                }), Button.of(Lang.t("gradient.to_painter"), () -> {
                    s.pattern = pattern;
                    s.tool = Tool.GRADIENT;
                    open(editor);
                }));
    }

    private static void open(boolean editor) {
        if (!editor) {
            Minecraft.getInstance().gui.setScreen(new EditorScreen());
        }
    }

    private static void add(String state) {
        if (state != null) {
            INPUT.add(state);
        }
    }

    /** Items of up to nine blocks into the hotbar, or one into the slot in the hand. */
    static void give(List<String> blocks) {
        int slot = blocks.size() == 1 ? Minecraft.getInstance().player.getInventory().getSelectedSlot() : 0;
        ClientState.get().action("give_blocks", ActionArgs.create().put("blocks", String.join("|", blocks.subList(0, Math.min(9, blocks.size())))).put("slot", slot));
    }
}
