package org.jdownloader.extensions.jdlocalwebui

import dev.jdlocal.server.LocalWebServer
import org.jdownloader.extensions.ExtensionConfigPanel
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.JTextField
import javax.swing.SpinnerNumberModel

class JDLocalWebUIConfigPanel(
    private val localExtension: JDLocalWebUIExtension,
) : ExtensionConfigPanel<JDLocalWebUIExtension>(localExtension) {
    private val hostField = JTextField(20)
    private val portSpinner = JSpinner(SpinnerNumberModel(LocalWebServer.DEFAULT_PORT, 1, 65535, 1))

    init {
        addDescriptionPlain("Local Web UI address. Changes are applied when this panel is saved.")
        add(JPanel(GridBagLayout()).apply {
            val labelConstraints = GridBagConstraints().apply {
                anchor = GridBagConstraints.LINE_START
                insets = Insets(4, 0, 4, 12)
            }
            val fieldConstraints = GridBagConstraints().apply {
                gridx = 1
                weightx = 1.0
                fill = GridBagConstraints.HORIZONTAL
                insets = Insets(4, 0, 4, 0)
            }
            add(JLabel("Bind host"), labelConstraints.apply { gridx = 0; gridy = 0 })
            add(hostField, fieldConstraints.apply { gridy = 0 })
            add(JLabel("Port"), labelConstraints.apply { gridx = 0; gridy = 1 })
            add(portSpinner, fieldConstraints.apply { gridy = 1 })
        })
        addDescriptionPlain("No authentication is used. Keep 127.0.0.1 unless you intentionally want LAN access.")
        updateContents()
    }

    override fun save() {
        val host = hostField.text.trim()
        val port = (portSpinner.value as Number).toInt()
        try {
            localExtension.applyEndpoint(host, port)
        } catch (error: Exception) {
            JOptionPane.showMessageDialog(
                null,
                error.message ?: "Could not apply the Web UI address.",
                "JD Local Web UI",
                JOptionPane.ERROR_MESSAGE,
            )
            updateContents()
        }
    }

    override fun updateContents() {
        hostField.text = localExtension.settings.bindHost.ifBlank { LocalWebServer.DEFAULT_HOST }
        portSpinner.value = localExtension.settings.port.takeIf { it in 1..65535 } ?: LocalWebServer.DEFAULT_PORT
    }
}
