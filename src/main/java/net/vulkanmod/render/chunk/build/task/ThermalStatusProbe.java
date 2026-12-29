package net.vulkanmod.render.chunk.build.task;

import org.lwjgl.system.JNI;
import org.lwjgl.system.Library;
import org.lwjgl.system.SharedLibrary;

/** NDK probe; called only by a builder worker, never each frame.
 * Unknown (-1) is deliberately distinct from NONE (0).
 */
final class ThermalStatusProbe implements AutoCloseable {
    private SharedLibrary library;
    private long manager, getStatus, release;
    private boolean attempted;
    synchronized int sample() {
        try {
            if (!attempted) {
                attempted = true;
                library = Library.loadNative(ThermalStatusProbe.class, "vulkanmod", "libandroid.so");
                long acquire = library.getFunctionAddress("AThermal_acquireManager");
                getStatus = library.getFunctionAddress("AThermal_getCurrentThermalStatus");
                release = library.getFunctionAddress("AThermal_releaseManager");
                if (acquire == 0 || getStatus == 0 || release == 0) { close(); return -1; }
                manager = JNI.invokeP(acquire);
                if (manager == 0) { close(); return -1; }
            }
            if (manager == 0) return -1;
            int status = JNI.invokePI(manager, getStatus);
            return status >= 0 && status <= 6 ? status : -1;
        } catch (RuntimeException | LinkageError e) {
            close();
            return -1;
        }
    }
    @Override public synchronized void close() {
        if (manager != 0 && release != 0) JNI.invokePV(manager, release);
        manager = 0;
        if (library != null) { library.free(); library = null; }
        attempted = true;
    }
}
