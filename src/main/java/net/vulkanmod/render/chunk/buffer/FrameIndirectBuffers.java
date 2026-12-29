package net.vulkanmod.render.chunk.buffer;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Render-thread-owned buffer slots. Retirement must be deferred until GPU use is safe. */
public final class FrameIndirectBuffers<T> {
    private final Supplier<T> allocate;
    private final Consumer<T> retire;
    private Object[] slots;
    private boolean eager;

    public FrameIndirectBuffers(int frames, boolean eager, Supplier<T> allocate, Consumer<T> retire) {
        this.allocate = Objects.requireNonNull(allocate);
        this.retire = Objects.requireNonNull(retire);
        resize(frames, eager);
    }

    public int size() { return slots.length; }

    @SuppressWarnings("unchecked")
    public T peek(int frame) { return (T) slots[frame]; }

    public T getOrCreate(int frame) {
        T value = peek(frame);
        if (value == null) {
            value = Objects.requireNonNull(allocate.get());
            slots[frame] = value;
        }
        return value;
    }

    // At the terrain setup boundary, only release the slot for the current frame.
    // The renderer's deferred-free queue protects work recorded earlier in this frame.
    public T prepare(int frame, boolean eagerNow) {
        if (eagerNow) {
            if (!eager) {
                ensureAll();
                eager = true;
            }
            return getOrCreate(frame);
        }
        eager = false;
        release(frame);
        return null;
    }

    // Resize is called only after the renderer waits for all GPU work.
    public void resize(int frames, boolean eagerNow) {
        if (frames <= 0) throw new IllegalArgumentException("frames");
        releaseAll();
        slots = new Object[frames];
        if (eagerNow) {
            try {
                ensureAll();
                eager = true;
            } catch (RuntimeException | Error failure) {
                releaseAll();
                throw failure;
            }
        }
    }

    public void releaseAll() {
        if (slots == null) return;
        for (int i = 0; i < slots.length; i++) release(i);
        eager = false;
    }

    private void ensureAll() {
        for (int i = 0; i < slots.length; i++) getOrCreate(i);
    }

    private void release(int frame) {
        T value = peek(frame);
        if (value != null) {
            retire.accept(value);
            slots[frame] = null;
        }
    }
}
