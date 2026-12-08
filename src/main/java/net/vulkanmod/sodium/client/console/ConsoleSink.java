package net.vulkanmod.sodium.client.console;

import net.vulkanmod.sodium.client.console.message.MessageLevel;
import org.jspecify.annotations.NonNull;

public interface ConsoleSink {
    void logMessage(@NonNull MessageLevel level, @NonNull String text, boolean translatable, double duration);
}
