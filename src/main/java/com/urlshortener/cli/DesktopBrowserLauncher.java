package com.urlshortener.cli;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class DesktopBrowserLauncher implements BrowserLauncher {
    private static final Logger LOGGER = Logger.getLogger(DesktopBrowserLauncher.class.getName());

    @Override
    public boolean open(URI shortUrl) {
        try {
            if (!Desktop.isDesktopSupported()) {
                return false;
            }
            Desktop desktop = Desktop.getDesktop();
            if (!desktop.isSupported(Desktop.Action.BROWSE)) {
                return false;
            }
            desktop.browse(shortUrl);
            return true;
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            LOGGER.log(Level.FINE, "Desktop API не смог открыть короткий URL.", e);
            return false;
        }
    }
}
