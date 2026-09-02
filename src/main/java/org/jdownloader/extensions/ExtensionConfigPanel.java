package org.jdownloader.extensions;

import java.awt.Component;

/** Compile-only-compatible shim. JDownloader supplies the real type at runtime. */
public abstract class ExtensionConfigPanel<T extends AbstractExtension<?, ?>> {
    protected ExtensionConfigPanel(T extension) {}
    public Component add(Component component) { return component; }
    public javax.swing.JLabel addDescriptionPlain(String text) { return new javax.swing.JLabel(text); }
    public abstract void save();
    public abstract void updateContents();
}
