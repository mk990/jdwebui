package org.jdownloader.extensions.jdlocalwebui;

import jd.plugins.ExtensionConfigInterface;
import org.appwork.storage.config.annotations.DefaultIntValue;
import org.appwork.storage.config.annotations.DefaultStringValue;

public interface JDLocalWebUIConfig extends ExtensionConfigInterface {
    @DefaultStringValue("127.0.0.1")
    String getBindHost();

    void setBindHost(String host);

    @DefaultIntValue(3129)
    int getPort();

    void setPort(int port);
}
