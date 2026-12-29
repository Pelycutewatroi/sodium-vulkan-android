package net.vulkanmod.render.chunk.build.task;

import com.google.common.collect.Queues;
import net.vulkanmod.Initializer;
import net.vulkanmod.config.Platform;
import java.util.LinkedHashMap;
import net.vulkanmod.render.chunk.ChunkArea;
import net.vulkanmod.render.chunk.ChunkAreaManager;
import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.render.chunk.buffer.DrawBuffers;
import net.vulkanmod.render.chunk.build.UploadBuffer;
import net.vulkanmod.render.chunk.build.thread.BuilderResources;
import net.vulkanmod.render.chunk.build.thread.ThreadBuilderPack;
import net.vulkanmod.render.vertex.TerrainRenderType;
import org.jetbrains.annotations.Nullable;

import java.util.Queue;

public class TaskDispatcher {
    private final Queue<CompileResult> compileResults = Queues.newLinkedBlockingDeque();
    public final ThreadBuilderPack fixedBuffers;

    private volatile boolean stopThreads;
    private Thread[] threads;
    private BuilderResources[] resources;
    private volatile int idleThreads;
    private final boolean adaptive = Initializer.CONFIG.thermalAwareChunkScheduler;
    private AdaptiveChunkBudget budget;
    private LinkedHashMap<RenderSection, ChunkTask> urgentBuilds, regularBuilds, sorts;
    private int active, burst;
    private long nextThermalPoll;
    private int thermalStatus = -1;
    private ThermalStatusProbe thermalProbe;

    public boolean isAdaptive() { return adaptive; }
    private int pendingCount() { return urgentBuilds.size() + regularBuilds.size() + sorts.size(); }
    public synchronized boolean canAdmitBuild() {
        return !adaptive || (!stopThreads && budget != null &&
                urgentBuilds.size() + regularBuilds.size() + active < budget.queueCap());
    }
    public synchronized long snapshotBudgetNanos() { return budget.snapshotBudgetNanos(); }
    public synchronized int admissionCount() { return budget.admissionCount(); }
    private final Queue<ChunkTask> highPriorityTasks = Queues.newConcurrentLinkedQueue();
    private final Queue<ChunkTask> lowPriorityTasks = Queues.newConcurrentLinkedQueue();

    public TaskDispatcher() {
        this.fixedBuffers = new ThreadBuilderPack();

        this.stopThreads = true;
    }

    public void createThreads() {
        int n = Math.max((Runtime.getRuntime().availableProcessors() - 1) / 2, 1);
        createThreads(n);
    }

    public void createThreads(int n) {
        if (!this.stopThreads) {
            this.stopThreads();
        }

        this.stopThreads = false;

        if (this.resources != null) {
            for (BuilderResources resources : this.resources) {
                resources.free();
            }
        }

        // Auto select thread count
        if (n == 0) {
            n = Math.max((Runtime.getRuntime().availableProcessors() - 1) / 2, 1);
        }

        if (adaptive) {
            discardCompleted();
            urgentBuilds = new LinkedHashMap<>();
            regularBuilds = new LinkedHashMap<>();
            sorts = new LinkedHashMap<>();
            budget = new AdaptiveChunkBudget(n);
            active = burst = 0;
            thermalStatus = -1;
            nextThermalPoll = 0;
            thermalProbe = Platform.isAndroid() ? new ThermalStatusProbe() : null;
        }
        this.threads = new Thread[n];
        this.resources = new BuilderResources[n];

        for (int i = 0; i < n; i++) {
            BuilderResources builderResources = new BuilderResources();
            Thread thread = new Thread(() -> runTaskThread(builderResources),
                                       "Builder-" + i);
            thread.setPriority(Thread.NORM_PRIORITY);

            this.threads[i] = thread;
            this.resources[i] = builderResources;
            thread.start();
        }
    }

    private void runTaskThread(BuilderResources builderResources) {
        if (adaptive) { runAdaptiveThread(builderResources); return; }
        while (!this.stopThreads) {
            ChunkTask task = this.pollTask();

            if (task == null)
                synchronized (this) {
                    try {
                        this.idleThreads++;
                        this.wait();
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    }
                    this.idleThreads--;
                }

            if (task == null)
                continue;

            task.runTask(builderResources);
        }
    }

    private static ChunkTask take(LinkedHashMap<RenderSection, ChunkTask> queue) {
        var iterator = queue.values().iterator();
        if (!iterator.hasNext()) return null;
        ChunkTask task = iterator.next();
        iterator.remove();
        return task;
    }

    private void runAdaptiveThread(BuilderResources builderResources) {
        while (true) {
            ChunkTask task;
            boolean pollThermal;
            synchronized (this) {
                while (!stopThreads && (pendingCount() == 0 || active >= budget.workers()
                        || compileResults.size() >= budget.completedCap())) {
                    idleThreads++;
                    try { wait(); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    finally { idleThreads--; }
                }
                if (stopThreads) return;
                // At least one regular build per 8 urgent/sort jobs when one is waiting.
                if (burst >= 8 && !regularBuilds.isEmpty()) {
                    task = take(regularBuilds);
                    burst = 0;
                } else {
                    // Alternate urgent builds and transparency sorting under contention.
                    task = (burst & 1) == 0 ? take(urgentBuilds) : take(sorts);
                    if (task == null) task = take(urgentBuilds);
                    if (task == null) task = take(sorts);
                    if (task == null) { task = take(regularBuilds); burst = 0; }
                    else burst = (burst + 1) % 9;
                }
                if (task == null) continue;
                if (task.cancelled.get()) continue;
                active++;
                long now = System.nanoTime();
                pollThermal = thermalProbe != null && now >= nextThermalPoll;
                if (pollThermal) nextThermalPoll = now + 5_000_000_000L;
            }
            long start = System.nanoTime();
            try {
                if (pollThermal) {
                    int sampled = thermalProbe.sample();
                    synchronized (this) { thermalStatus = sampled; }
                }
                task.runTask(builderResources);
            } finally {
                synchronized (this) {
                    if (task instanceof BuildTask && !task.cancelled.get())
                        budget.buildSample(System.nanoTime() - start);
                    active--;
                    notifyAll();
                }
            }
        }
    }

    public void schedule(ChunkTask chunkTask) {
        if (chunkTask == null)
            return;
        if (adaptive) {
            synchronized (this) {
                if (stopThreads) { chunkTask.cancel(); return; }
                ChunkTask previous;
                if (chunkTask instanceof SortTransparencyTask) {
                    previous = sorts.put(chunkTask.section, chunkTask);
                    if (previous != null) previous.cancel();
                } else {
                    previous = urgentBuilds.remove(chunkTask.section);
                    if (previous != null) previous.cancel();
                    previous = regularBuilds.remove(chunkTask.section);
                    if (previous != null) previous.cancel();
                    (chunkTask.highPriority ? urgentBuilds : regularBuilds).put(chunkTask.section, chunkTask);
                }
                notifyAll();
            }
            return;
        }

        if (chunkTask.highPriority) {
            this.highPriorityTasks.offer(chunkTask);
        }
        else {
            this.lowPriorityTasks.offer(chunkTask);
        }

        synchronized (this) {
            this.notify();
        }
    }

    @Nullable
    private ChunkTask pollTask() {
        ChunkTask task = this.highPriorityTasks.poll();

        if (task == null)
            task = this.lowPriorityTasks.poll();

        return task;
    }

    public void stopThreads() {
        if (this.stopThreads)
            return;

        this.stopThreads = true;

        synchronized (this) {
            this.notifyAll();
        }

        for (Thread thread : this.threads) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
        }
        if (adaptive) {
            if (thermalProbe != null) { thermalProbe.close(); thermalProbe = null; }
            clearBatchQueue();
            discardCompleted();
        }
    }

    public boolean updateSections() {
        if (adaptive) return updateAdaptiveSections();
        CompileResult result;
        boolean flag = false;
        while ((result = this.compileResults.poll()) != null) {
            flag = true;
            doSectionUpdate(result);
        }

        return flag;
    }

    private boolean updateAdaptiveSections() {
        int count;
        long deadline;
        synchronized (this) {
            if (stopThreads || budget == null) return false;
            int backlog = compileResults.size();
            long now = System.nanoTime();
            budget.frame(now, pendingCount(), active, backlog, thermalStatus);
            count = budget.uploadCount(backlog);
            deadline = now + budget.uploadBudgetNanos(backlog);
            notifyAll();
        }
        boolean updated = false;
        for (int i = 0; i < count && (i == 0 || System.nanoTime() < deadline); i++) {
            CompileResult result = compileResults.poll();
            if (result == null) break;
            if (!result.renderSection.acceptsResult(result)) {
                result.releaseBuffers();
                continue;
            }
            ChunkArea area = result.renderSection.getChunkArea();
            ChunkAreaManager manager = WorldRenderer.getInstance().getChunkAreaManager();
            if (manager == null || area == null || manager.getChunkArea(area.index) != area) {
                result.releaseBuffers();
                continue;
            }
            long start = System.nanoTime();
            doSectionUpdate(result);
            updated = true;
            synchronized (this) { budget.uploadSample(System.nanoTime() - start); }
        }
        synchronized (this) { notifyAll(); }
        return updated;
    }

    public void scheduleSectionUpdate(CompileResult result, ChunkTask origin) {
        if (adaptive) result.originTask = origin;
        scheduleSectionUpdate(result);
    }

    private void discardCompleted() {
        CompileResult result;
        while ((result = compileResults.poll()) != null) result.releaseBuffers();
    }

    public void scheduleSectionUpdate(CompileResult compileResult) {
        this.compileResults.add(compileResult);
    }

    private void doSectionUpdate(CompileResult compileResult) {
        RenderSection section = compileResult.renderSection;
        ChunkArea renderArea = section.getChunkArea();
        DrawBuffers drawBuffers = renderArea.getDrawBuffers();

        // Check if area has been dismissed before uploading
        ChunkAreaManager chunkAreaManager = WorldRenderer.getInstance().getChunkAreaManager();
        if (chunkAreaManager.getChunkArea(renderArea.index) != renderArea) {
            compileResult.renderedLayers.values()
                                        .forEach(UploadBuffer::release);
            return;
        }

        if (compileResult.fullUpdate) {
            var renderLayers = compileResult.renderedLayers;
            for (TerrainRenderType renderType : TerrainRenderType.VALUES) {
                UploadBuffer uploadBuffer = renderLayers.get(renderType);

                if (uploadBuffer != null) {
                    drawBuffers.upload(section, uploadBuffer, renderType);
                }
                else {
                    section.resetDrawParameters(renderType);
                }
            }

            compileResult.updateSection();
        }
        else {
            UploadBuffer uploadBuffer = compileResult.renderedLayers.get(TerrainRenderType.TRANSLUCENT);
            drawBuffers.upload(section, uploadBuffer, TerrainRenderType.TRANSLUCENT);
        }
    }

    public boolean isIdle() {
        if (adaptive) {
            synchronized (this) { return stopThreads || (pendingCount() == 0 && active == 0 && compileResults.isEmpty()); }
        }
        return this.idleThreads == this.threads.length && this.compileResults.isEmpty();
    }

    public void clearBatchQueue() {
        if (adaptive) {
            synchronized (this) {
                for (var q : java.util.List.of(urgentBuilds, regularBuilds, sorts)) {
                    q.values().forEach(ChunkTask::cancel);
                    q.clear();
                }
                notifyAll();
            }
            return;
        }
        while (!this.highPriorityTasks.isEmpty()) {
            ChunkTask chunkTask = this.highPriorityTasks.poll();
            if (chunkTask != null) {
                chunkTask.cancel();
            }
        }

        while (!this.lowPriorityTasks.isEmpty()) {
            ChunkTask chunkTask = this.lowPriorityTasks.poll();
            if (chunkTask != null) {
                chunkTask.cancel();
            }
        }
    }

    public String getStats() {
        if (adaptive) {
            synchronized (this) {
                if (budget == null) return "Adaptive workers stopped";
                return String.format("Workers: %d/%d, queued: %d, uploads: %d, thermal: %s",
                        active, budget.workers(), pendingCount(), compileResults.size(),
                        thermalStatus < 0 ? "unavailable" : Integer.toString(thermalStatus));
            }
        }
        int taskCount = highPriorityTasks.size() + lowPriorityTasks.size();
        return String.format("iT: %d Ts: %d", this.idleThreads, taskCount);
    }

    public BuilderResources[] getResourcesArray() {
        return resources;
    }
}
