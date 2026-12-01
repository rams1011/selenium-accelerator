package com.accelerator.secrets;

import ch.qos.logback.classic.pattern.MessageConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * Logback's %msg with secrets masked. The accelerator's logback.xml uses it; in your own logback.xml add
 * {@code <conversionRule conversionWord="msg" converterClass="com.accelerator.secrets.MaskingMessageConverter"/>}.
 */
public class MaskingMessageConverter extends MessageConverter {

    @Override
    public String convert(ILoggingEvent event) {
        return SecretMasker.mask(super.convert(event));
    }
}
