package dev.seraphicness.linkbuilder.mod.state;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.common.i18n.Tr;

/** What the right mouse button does in the editor. */
public enum Tool {
    NONE(Tr.t("command.none")),
    SELECT(Tr.t("editor.selection")),
    MAGIC_SELECT(Tr.t("selection.magic_selection")),
    LASSO(Tr.t("editor.lasso")),
    BRUSH(Tr.t("tool.brush")),
    PLACE(Tr.t("tool.build")),
    SHAPE(Tr.t("editor.shape")),
    PATH(Tr.t("editor.path")),
    POINTS(Tr.t("tool.control_point_shape")),
    PASTE(Tr.t("clipboard.paste")),
    FURNITURE(Tr.t("tool.furniture")),
    DISPLAY(Tr.t("editor.display")),
    GIZMO(Tr.t("editor.gizmo")),
    MARKER(Tr.t("tool.marker")),
    RULER(Tr.t("tool.ruler")),
    ANNOTATE(Tr.t("tool.annotation")),
    INSPECT(Tr.t("tool.inspect")),
    FLUID(Tr.t("tool.fluid")),
    QUICK(Tr.t("tool.quick")),
    EXTRUDE(Tr.t("axtool.extrude")),
    SLOPE(Tr.t("axtool.slope")),
    GRADIENT(Tr.t("axtool.gradient_painter")),
    MODIFY(Tr.t("axtool.modify")),
    TEXT(Tr.t("axtool.text"));

    private final String label;

    Tool(String label) {
        this.label = label;
    }

    public String label() {
        return Lang.render(label);
    }
}
