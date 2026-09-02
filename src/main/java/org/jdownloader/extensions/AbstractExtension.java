package org.jdownloader.extensions;

import jd.plugins.AddonPanel;
import jd.plugins.ExtensionConfigInterface;
import org.appwork.txtresource.TranslateInterface;

/**
 * Build shim matching JDownloader's extension surface. The release jar excludes
 * this package so the host's classes are always used.
 */
public abstract class AbstractExtension<C extends ExtensionConfigInterface, T extends TranslateInterface> {
    public C getSettings() { return null; }
    public boolean isEnabled() { return false; }
    protected abstract void initExtension() throws StartException;
    protected abstract void start() throws StartException;
    protected abstract void stop() throws StopException;
    public abstract String getIconKey();
    public abstract boolean isHeadlessRunnable();
    public abstract boolean hasConfigPanel();
    public abstract ExtensionConfigPanel<?> getConfigPanel();
    public abstract AddonPanel<? extends AbstractExtension<C, T>> getGUI();
    public abstract String getDescription();
    public String getName() { return getClass().getSimpleName(); }
    public boolean isDefaultEnabled() { return false; }
}
