package com.betterdrehmal.client.compat;

import com.betterdrehmal.client.gui.BetterDrehmalConfigScreen;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

public class ModMenuCompat implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return BetterDrehmalConfigScreen::new;
    }
}
