package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.market.MapLayout;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.item.ItemStack;

import java.util.List;

/** Draws up to nine maps in a square the way their owner has arranged them. */
final class MapBundle {
    static void render(Ui ui, HubHost host, Rect square, List<ItemStack> maps, MapLayout layout, Icon placeholder) {
        ui.gradient(square, square.w() / 16, Theme.COVER_TOP, Theme.COVER_BOTTOM);
        if (maps.isEmpty()) ui.icon(placeholder, square.centerX(), square.centerY(), square.w() * 0.36F, 0xFF75757C);
        float scale = square.w() / Math.max(layout.width, layout.height), size = ui.wholePixels(scale * MapLayout.UNIT);
        scale = size / MapLayout.UNIT;
        float left = ui.wholePixels(square.centerX() - layout.width * scale / 2), top = ui.wholePixels(square.centerY() - layout.height * scale / 2);
        for (int i = 0; i < maps.size(); i++) {
            map(ui, host, new Rect(left + layout.x(i) * scale, top + layout.y(i) * scale, size, size), maps.get(i));
        }
    }

    static void map(Ui ui, HubHost host, Rect area, ItemStack map) {
        PixelImage picture = host.mapPicture(map);
        // Only the server knows the picture, and it has not sent it yet.
        if (picture == null) ui.icon(Icon.MAP, area.centerX(), area.centerY(), area.w() * 0.4F, 0xFF75757C);
        else ui.image(picture, area);
    }

    private MapBundle() {}
}
