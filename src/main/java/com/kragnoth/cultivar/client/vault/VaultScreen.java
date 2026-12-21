package com.kragnoth.cultivar.client.vault;

import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.KeyEvent;
import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.core.genetics.Genetics;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.content.vault.VaultMenu;
import com.kragnoth.cultivar.content.vault.VaultPayloads;
import com.kragnoth.cultivar.content.vault.VaultStorage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Seed Vault screen. The species list: one tile per species with its total; left-click a tile for that species' seeds,
 * right-click to take its best seed (a stack; with shift, one). The species view: assayed seeds ranked (click the
 * header to change the order), one row per distinct seed with its four stats and count, then the unassayed pile; click
 * a row to take a stack (shift: one). Data arrives a page at a time from the server ({@link VaultPayloads}).
 */
public class VaultScreen extends AbstractContainerScreen<VaultMenu> {
    private static final Identifier CHEST = Identifier.withDefaultNamespace("textures/gui/container/generic_54.png");
    private static final int COLS = 9, ROWS = 5, TILE = 18, GRID_X = 8, GRID_Y = 18;
    private static final int ROW_H = 12;

    private EditBox search;
    private int page;
    private @Nullable Identifier openSpecies;
    private int sort;
    private int detailPage;

    public VaultScreen(VaultMenu menu, Inventory inv, Component title) {
        super(menu, inv, title, 176, 222);
        inventoryLabelY = imageHeight - 94;
    }

    @Override
    protected void init() {
        super.init();
        search = new EditBox(font, leftPos + 82, topPos + 5, 86, 10, Component.translatable("cultivar.vault.search"));
        search.setBordered(false);
        search.setTextColor(0xFFFFFFFF);
        search.setHint(Component.translatable("cultivar.vault.search").withStyle(ChatFormatting.DARK_GRAY));
        search.setResponder(s -> page = 0);
        addRenderableWidget(search);
    }

    // ---------------------------------------------------------------- data

    private List<VaultPayloads.SpeciesList.Species> filtered() {
        String q = search == null ? "" : search.getValue().toLowerCase(Locale.ROOT);
        List<VaultPayloads.SpeciesList.Species> out = new ArrayList<>();
        for (var s : menu.species) {
            if (q.isEmpty() || name(s.species()).getString().toLowerCase(Locale.ROOT).contains(q)) {
                out.add(s);
            }
        }
        return out;
    }

    private @Nullable Holder<Plant> plant(Identifier id) {
        if (minecraft == null || minecraft.level == null) {
            return null;
        }
        return minecraft.level.registryAccess().lookupOrThrow(CultivarRegistries.PLANT)
                .get(ResourceKey.create(CultivarRegistries.PLANT, id)).orElse(null);
    }

    private ItemStack icon(Identifier id) {
        Holder<Plant> p = plant(id);
        return p == null ? ItemStack.EMPTY : CultivarSeedItem.of(Genome.base(p));
    }

    private Component name(Identifier id) {
        Holder<Plant> p = plant(id);
        return p == null ? Component.literal(id.toString()) : CultivarSeedItem.plantName(Genome.base(p));
    }

    private void send(VaultPayloads.Action.Kind kind, Identifier species, Optional<Genome> genome, boolean one) {
        ClientPacketDistributor.sendToServer(VaultPayloads.Action.of(menu.containerId, kind, species, sort, detailPage, genome, one));
    }

    private static String compact(long n) {
        if (n < 1000) {
            return Long.toString(n);
        }
        if (n < 1_000_000) {
            return (n / 100) / 10.0 + "k";
        }
        return (n / 100_000) / 10.0 + "M";
    }

    // ---------------------------------------------------------------- render

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        super.extractBackground(g, mouseX, mouseY, partial);
        g.blit(RenderPipelines.GUI_TEXTURED, CHEST, leftPos, topPos, 0, 0, imageWidth, 6 * 18 + 17, 256, 256);
        g.blit(RenderPipelines.GUI_TEXTURED, CHEST, leftPos, topPos + 6 * 18 + 17, 0, 126, imageWidth, 96, 256, 256);
        // Cover the chest's slot grid: the vault draws its own tiles and rows there.
        g.fill(leftPos + 7, topPos + 17, leftPos + 169, topPos + 125, 0xFF8B8B8B);
        g.fill(leftPos + 80, topPos + 4, leftPos + 169, topPos + 15, 0xFF000000);
        // Input slot frame.
        g.fill(leftPos + VaultMenu.INPUT_X - 1, topPos + VaultMenu.INPUT_Y - 1, leftPos + VaultMenu.INPUT_X + 17,
                topPos + VaultMenu.INPUT_Y + 17, 0xFF373737);
        g.fill(leftPos + VaultMenu.INPUT_X, topPos + VaultMenu.INPUT_Y, leftPos + VaultMenu.INPUT_X + 16,
                topPos + VaultMenu.INPUT_Y + 16, 0xFF8B8B8B);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        super.extractRenderState(g, mouseX, mouseY, partial);
        if (openSpecies == null) {
            renderSpecies(g, mouseX, mouseY);
        } else {
            renderDetail(g, mouseX, mouseY);
        }
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.text(font, title, titleLabelX, titleLabelY, 0xFF404040, false);
        g.text(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0xFF404040, false);
        g.text(font, Component.translatable("cultivar.vault.input"), VaultMenu.INPUT_X - 30, VaultMenu.INPUT_Y + 4, 0xFF404040, false);
    }

    private void renderSpecies(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        var list = filtered();
        int perPage = COLS * ROWS;
        int pages = Math.max(1, (list.size() + perPage - 1) / perPage);
        page = Math.clamp(page, 0, pages - 1);
        for (int i = 0; i < perPage && page * perPage + i < list.size(); i++) {
            var s = list.get(page * perPage + i);
            int x = leftPos + GRID_X + (i % COLS) * TILE, y = topPos + GRID_Y + (i / COLS) * TILE;
            g.fill(x, y, x + 16, y + 16, 0xFF6F6F6F);
            g.item(icon(s.species()), x, y);
            String count = compact(s.assayed() + s.unassayed());
            g.pose().pushMatrix();
            g.pose().scale(0.5f, 0.5f);
            g.text(font, count, (x + 17) * 2 - font.width(count), (y + 12) * 2, 0xFFFFFFFF, true);
            g.pose().popMatrix();
            if (mouseX >= x && mouseX < x + 16 && mouseY >= y && mouseY < y + 16) {
                g.fill(x, y, x + 16, y + 16, 0x60FFFFFF);
                g.setComponentTooltipForNextFrame(font, List.of(name(s.species()),
                        Component.translatable("cultivar.vault.tile.assayed", String.format("%,d", s.assayed())).withStyle(ChatFormatting.AQUA),
                        Component.translatable("cultivar.vault.tile.unassayed", String.format("%,d", s.unassayed())).withStyle(ChatFormatting.GRAY),
                        Component.translatable("cultivar.vault.tile.hint").withStyle(ChatFormatting.DARK_GRAY)), mouseX, mouseY);
            }
        }
        if (list.isEmpty()) {
            g.centeredText(font, Component.translatable(menu.species.isEmpty() ? "cultivar.vault.empty" : "cultivar.vault.no_match"),
                    leftPos + 88, topPos + 60, 0xFFE0E0E0);
        }
        pager(g, page, pages, mouseX, mouseY);
    }

    private void pager(GuiGraphicsExtractor g, int page, int pages, int mouseX, int mouseY) {
        int y = topPos + 112;
        g.text(font, "<", leftPos + 10, y + 4, page > 0 ? 0xFFFFFFFF : 0xFF606060, true);
        g.text(font, (page + 1) + "/" + pages, leftPos + 22, y + 4, 0xFF404040, false);
        g.text(font, ">", leftPos + 50, y + 4, page < pages - 1 ? 0xFFFFFFFF : 0xFF606060, true);
    }

    private void renderDetail(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x0 = leftPos + 8, y0 = topPos + 18;
        g.text(font, "←", x0, y0, 0xFFFFFFFF, true); // back
        g.text(font, name(openSpecies), x0 + 10, y0, 0xFFFFFFFF, true);
        String sortLabel = Component.translatable("cultivar.vault.sort." + VaultStorage.Sort.values()[sort].name().toLowerCase(Locale.ROOT)).getString();
        g.text(font, sortLabel, leftPos + 168 - font.width(sortLabel), y0, 0xFFFFE080, true);
        var d = menu.detail;
        if (d == null || !d.page().species().equals(openSpecies)) {
            return;
        }
        int y = y0 + 12;
        int hx = x0 + 14;
        for (var stat : CoreModule.STATS.getEntries()) { // column heads: the stats' short names
            g.text(font, Component.translatable("stat.cultivar." + stat.getId().getPath() + ".short"), hx, y, 0xFF404040, false);
            hx += 22;
        }
        g.text(font, Component.translatable("cultivar.vault.count"), leftPos + 168 - font.width(Component.translatable("cultivar.vault.count")), y, 0xFF404040, false);
        y += 10;
        for (var row : d.rows()) {
            boolean hover = mouseX >= x0 && mouseX < leftPos + 168 && mouseY >= y - 1 && mouseY < y + ROW_H - 1;
            if (hover) {
                g.fill(x0 - 1, y - 2, leftPos + 169, y + ROW_H - 2, 0x40FFFFFF);
            }
            ItemStack seed = CultivarSeedItem.of(row.genome(), true);
            g.pose().pushMatrix();
            g.pose().translate(x0, y - 2);
            g.pose().scale(0.625f, 0.625f);
            g.item(seed, 0, 0);
            g.pose().popMatrix();
            int sx = x0 + 14;
            for (var stat : CoreModule.STATS.getEntries()) {
                int v = Genetics.expressed(row.genome(), stat.getKey(), Genetics.current());
                g.text(font, Integer.toString(v), sx, y, 0xFFFFFFFF, true);
                sx += 22;
            }
            String count = String.format("%,d", row.count());
            g.text(font, count, leftPos + 168 - font.width(count), y, 0xFFE0E0E0, true);
            y += ROW_H;
        }
        if (d.rows().isEmpty()) {
            g.text(font, Component.translatable("cultivar.vault.none_assayed"), x0 + 14, y, 0xFFE0E0E0, false);
            y += ROW_H;
        }
        // Unassayed pile.
        boolean hoverRaw = mouseX >= x0 && mouseX < leftPos + 168 && mouseY >= topPos + 100 && mouseY < topPos + 110;
        if (hoverRaw && d.unassayed() > 0) {
            g.fill(x0 - 1, topPos + 99, leftPos + 169, topPos + 110, 0x40FFFFFF);
        }
        g.text(font, Component.translatable("cultivar.vault.unassayed_row", String.format("%,d", d.unassayed())),
                x0 + 14, topPos + 101, d.unassayed() > 0 ? 0xFFC0C0C0 : 0xFF707070, true);
        pager(g, d.page().page(), d.page().pages(), mouseX, mouseY);
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        int button = event.button();
        boolean shift = event.hasShiftDown();
        if (openSpecies == null) {
            var list = filtered();
            int perPage = COLS * ROWS;
            int col = (int) Math.floor((mx - leftPos - GRID_X) / TILE), row = (int) Math.floor((my - topPos - GRID_Y) / TILE);
            if (col >= 0 && col < COLS && row >= 0 && row < ROWS) {
                int i = page * perPage + row * COLS + col;
                if (i < list.size()) {
                    Identifier s = list.get(i).species();
                    if (button == 0) {
                        openSpecies = s;
                        detailPage = 0;
                        send(VaultPayloads.Action.Kind.OPEN, s, Optional.empty(), false);
                    } else if (button == 1) {
                        send(VaultPayloads.Action.Kind.TAKE_BEST, s, Optional.empty(), shift);
                    }
                    return true;
                }
            }
            if (pagerClick(mx, my, () -> page--, () -> page++)) {
                return true;
            }
            return super.mouseClicked(event, doubleClick);
        }
        int x0 = leftPos + 8, y0 = topPos + 18;
        if (my >= y0 - 1 && my < y0 + 9) {
            if (mx < x0 + 9) { // back
                send(VaultPayloads.Action.Kind.CLOSE, openSpecies, Optional.empty(), false);
                openSpecies = null;
                menu.detail = null;
                return true;
            }
            if (mx > leftPos + 100) { // cycle the order
                sort = (sort + (button == 1 ? VaultStorage.Sort.values().length - 1 : 1)) % VaultStorage.Sort.values().length;
                detailPage = 0;
                send(VaultPayloads.Action.Kind.OPEN, openSpecies, Optional.empty(), false);
                return true;
            }
        }
        var d = menu.detail;
        if (d != null) {
            // The unassayed row has its own line under the ranked rows; check it first so it can always be clicked.
            if (mx >= x0 && mx < leftPos + 168 && my >= topPos + 100 && my < topPos + 110 && d.unassayed() > 0) {
                send(VaultPayloads.Action.Kind.TAKE_UNASSAYED, openSpecies, Optional.empty(), shift);
                return true;
            }
            int y = y0 + 22;
            for (var row : d.rows()) {
                if (mx >= x0 && mx < leftPos + 168 && my >= y - 1 && my < y + ROW_H - 1) {
                    send(VaultPayloads.Action.Kind.TAKE_GENOME, openSpecies, Optional.of(row.genome()), shift);
                    return true;
                }
                y += ROW_H;
            }
            int pages = d.page().pages();
            if (pagerClick(mx, my, () -> detailPage = Math.max(0, detailPage - 1), () -> detailPage = Math.min(pages - 1, detailPage + 1))) {
                send(VaultPayloads.Action.Kind.OPEN, openSpecies, Optional.empty(), false);
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private boolean pagerClick(double mx, double my, Runnable back, Runnable forward) {
        int y = topPos + 112;
        if (my < y + 2 || my > y + 14) {
            return false;
        }
        if (mx >= leftPos + 8 && mx < leftPos + 18) {
            back.run();
            return true;
        }
        if (mx >= leftPos + 48 && mx < leftPos + 58) {
            forward.run();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (openSpecies == null) {
            page += dy < 0 ? 1 : -1;
        } else if (menu.detail != null) {
            detailPage = Math.clamp(detailPage + (dy < 0 ? 1 : -1), 0, menu.detail.page().pages() - 1);
            send(VaultPayloads.Action.Kind.OPEN, openSpecies, Optional.empty(), false);
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (search.isFocused() && !event.isEscape()) { // let the search box have letters (and E), except Escape
            return search.keyPressed(event) || search.canConsumeInput() || super.keyPressed(event);
        }
        return super.keyPressed(event);
    }
}
