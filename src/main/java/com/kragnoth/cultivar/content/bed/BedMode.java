package com.kragnoth.cultivar.content.bed;

import com.kragnoth.slagworks.foundation.blockEntity.behaviour.scrollValue.INamedIconOptions;
import com.kragnoth.slagworks.foundation.gui.AllIcons;

import java.util.Locale;

/**
 * What a Planter Bed plot works toward, chosen plot-wide on Create's value panel (a wrench shows the box on a bed's
 * side):
 * <ul>
 *   <li>{@link #HARVEST}: fastest crops. Plants its best seed, harvests the moment a crop is ripe, never holds for
 *       breeding; grafting frames are taken down.</li>
 *   <li>{@link #BREED}: better and new seeds. Sets grafting frames on a checkerboard by itself and never harvests: ripe
 *       plants stay as parents, replanted as soon as a better seed of their species is stocked; improved children
 *       stay in stock, children of new species go to the outputs.</li>
 *   <li>{@link #DISMANTLE}: strips the plot back into stock and lets pipes empty every slot.</li>
 * </ul>
 */
public enum BedMode implements INamedIconOptions {
    HARVEST(AllIcons.I_TOOL_DEPLOY),
    BREED(AllIcons.I_PATTERN_CHECKERED),
    DISMANTLE(AllIcons.I_CLEAR);

    private final AllIcons icon;

    BedMode(AllIcons icon) {
        this.icon = icon;
    }

    @Override
    public AllIcons getIcon() {
        return icon;
    }

    @Override
    public String getTranslationKey() {
        return "cultivar.bed.mode." + name().toLowerCase(Locale.ROOT);
    }
}
