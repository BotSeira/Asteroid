package xyz.zcraft.asteroid.browser;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import xyz.zcraft.asteroid.exception.ApiException;
import xyz.zcraft.asteroid.network.ErrorCode;

import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Supplier;

public class BrowserService implements AutoCloseable {
    private final ConcurrentHashMap<UUID, BrowserInstance> browsers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ScheduledFuture<?>> cleanups = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "browser-cleanup");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService playwrightExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "browser-playwright");
        t.setDaemon(true);
        return t;
    });
    private final Playwright playwright;
    private final String proxy;
    private final Object LOCK = new Object();

    public BrowserService(String proxy) {
        this.playwright = runOnPlaywright(() -> Playwright.create());
        this.proxy = proxy;
    }

    <T> T runOnPlaywright(Supplier<T> task) {
        try {
            return playwrightExecutor.submit(task::get).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.FETCH_FAILED, "Browser operation interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) throw re;
            if (cause instanceof Error err) throw err;
            throw new RuntimeException(cause);
        }
    }

    void runVoidOnPlaywright(Runnable task) {
        runOnPlaywright(() -> {
            task.run();
            return null;
        });
    }

    public BrowserInstance createBrowser() {
        return createBrowser(false);
    }

    public BrowserInstance createBrowser(boolean keepAlive) {
        final BrowserInstance browserInstance = runOnPlaywright(() -> {
            final BrowserType.LaunchOptions launchOptions = new BrowserType.LaunchOptions()
                    .setHeadless(true);

            if (proxy != null && !proxy.isBlank()) {
                launchOptions.setProxy(proxy);
            }

            final Browser browser = playwright.chromium().launch(launchOptions);
            return new BrowserInstance(browser, keepAlive, this);
        });

        browsers.put(browserInstance.getUuid(), browserInstance);

        if (!keepAlive) {
            resetCleanups(browserInstance.getUuid());
        }

        return browserInstance;
    }

    private void resetCleanups(UUID uuid) {
        synchronized (LOCK) {
            final ScheduledFuture<?> remove = cleanups.remove(uuid);

            if (remove != null) {
                remove.cancel(false);
            }

            BrowserInstance instance = browsers.get(uuid);
            if (instance == null || instance.isKeepAlive()) {
                return;
            }

            final ScheduledFuture<?> schedule = scheduler.schedule(() -> {
                closeBrowser(uuid);
            }, 10, TimeUnit.MINUTES);

            cleanups.put(uuid, schedule);
        }
    }

    public BrowserInstance getBrowser(UUID uuid) {
        BrowserInstance instance = browsers.get(uuid);
        if (instance == null) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Browser not found");
        }
        if (!instance.isKeepAlive()) {
            resetCleanups(uuid);
        }
        return instance;
    }

    public void closeBrowser(UUID uuid) {
        BrowserInstance browserInstance;
        synchronized (LOCK) {
            ScheduledFuture<?> cleanup = cleanups.remove(uuid);
            if (cleanup != null) {
                cleanup.cancel(false);
            }
            browserInstance = browsers.remove(uuid);
        }
        if (browserInstance != null) {
            browserInstance.close();
        }
    }

    @Override
    public void close() {
        synchronized (LOCK) {
            cleanups.values().forEach(f -> f.cancel(false));
            cleanups.clear();
        }
        scheduler.shutdownNow();
        for (UUID uuid : browsers.keySet().toArray(UUID[]::new)) {
            BrowserInstance instance = browsers.remove(uuid);
            if (instance != null) {
                try {
                    instance.close();
                } catch (RuntimeException ignored) {
                }
            }
        }
        try {
            runVoidOnPlaywright(playwright::close);
        } catch (RuntimeException ignored) {
        } finally {
            playwrightExecutor.shutdownNow();
        }
    }
}
