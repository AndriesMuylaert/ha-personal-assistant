package be.sm08p.assistant.core;

/** One thread that does everything in order. In the app this is the main thread. */
public interface Loop {
    void post(Runnable task);

    void postDelayed(Runnable task, long ms);
}
