package tms.test;

import android.os.Process;
import android.util.Log;
import arc.Events;
import mindustry.Vars;
import mindustry.game.EventType.Trigger;
import mindustry.mod.Mod;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;

/** Test-only companion for devices with A720 cores on CPUs 0-3. Restart the game to reset. */
public final class AffinityProbe extends Mod {
    private long next;

    public AffinityProbe() {
        var request = Vars.dataDirectory.child("tms-a720.request");
        Events.run(Trigger.update, () -> {
            long now = System.nanoTime();
            if (now < next) return;
            next = now + 500_000_000L;
            if (!request.exists() || !request.delete()) return;
            try {
                // Launching the first child creates a process reaper thread. Include it in the list.
                String current = Integer.toString(Process.myTid());
                restrict(current);
                // On Android the child taskset -a may not see its parent's task directory.
                String[] threads = new File("/proc/self/task").list();
                if (threads == null) throw new IOException("Missing task list");
                for (String tid : threads) {
                    if (!tid.equals(current)) restrict(tid);
                }
                Log.i("TmsAffinity", "Processed " + threads.length + " threads");
            } catch (IOException | SecurityException e) {
                Log.e("TmsAffinity", "Cannot set game affinity", e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private static void restrict(String tid) throws IOException, InterruptedException {
        var child = new ProcessBuilder("/system/bin/taskset", "-p", "f", tid)
            .redirectErrorStream(true).start();
        String last = "";
        try (var output = new BufferedReader(new InputStreamReader(child.getInputStream()))) {
            for (String line; (line = output.readLine()) != null;) last = line;
        }
        if (child.waitFor() != 0 && new File("/proc/self/task", tid).exists()) {
            throw new IOException("Cannot set thread " + tid + " " + last);
        }
    }
}
