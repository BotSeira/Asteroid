package xyz.zcraft.asteroid.browser;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.LoadState;
import lombok.Getter;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import xyz.zcraft.asteroid.exception.ApiException;
import xyz.zcraft.asteroid.network.ErrorCode;

import java.util.*;

public class BrowserInstance implements AutoCloseable {
    private final BrowserContext context;
    private final Browser browser;
    private final BrowserService service;
    private final HashMap<UUID, Page> pages = new HashMap<>();
    @Getter
    private final UUID uuid;

    @Getter
    private final boolean keepAlive;

    public BrowserInstance(Browser browser, boolean keepAlive) {
        this(browser, keepAlive, null);
    }

    BrowserInstance(Browser browser, boolean keepAlive, BrowserService service) {
        this.browser = browser;
        this.service = service;
        context = browser.newContext(new Browser.NewContextOptions());
        this.uuid = UUID.randomUUID();
        this.keepAlive = keepAlive;
    }

    private <T> T run(java.util.function.Supplier<T> task) {
        return service == null ? task.get() : service.runOnPlaywright(task);
    }

    private Page requirePage(UUID uuid) {
        final Page page = pages.get(uuid);
        if (page == null) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Page not found");
        }
        return page;
    }

    public static String removeCssAndJs(String html) {
        Document doc = Jsoup.parse(html);

        doc.outputSettings().prettyPrint(false);
        doc.select("style, script, link[rel~=(?i)stylesheet]").remove();
        doc.select("[style]").removeAttr("style");

        for (Element element : doc.getAllElements()) {
            for (Attribute attr : new ArrayList<>(element.attributes().asList())) {
                if (attr.getKey().toLowerCase(Locale.ROOT).startsWith("on")) {
                    element.removeAttr(attr.getKey());
                }
            }
        }

        return doc.outerHtml();
    }

    public UUID createPage() {
        return run(() -> {
            final UUID uuid = UUID.randomUUID();
            pages.put(uuid, context.newPage());
            return uuid;
        });
    }

    public UUID createPage(String url) {
        return run(() -> {
            final UUID pageId = UUID.randomUUID();
            Page page = context.newPage();
            pages.put(pageId, page);
            page.navigate(url);
            return pageId;
        });
    }

    public Response navigatePage(UUID uuid, String url) {
        return run(() -> requirePage(uuid).navigate(url));
    }

    public String getPageContent(UUID uuid, boolean removeCssAndJs) {
        String content = run(() -> requirePage(uuid).content());
        if (removeCssAndJs) {
            content = removeCssAndJs(content);
        }
        return content;
    }

    public Object pageEval(UUID uuid, String expression) {
        return run(() -> requirePage(uuid).evaluate(expression));
    }

    public String getPageContent(UUID uuid, String selector, boolean removeCssAndJs) {
        String content = run(() -> requirePage(uuid).innerHTML(selector));
        if (removeCssAndJs) {
            content = removeCssAndJs(content);
        }
        return content;
    }

    public void waitForPage(UUID uuid, long timeout) {
        run(() -> {
            requirePage(uuid).waitForLoadState(LoadState.NETWORKIDLE, new Page.WaitForLoadStateOptions().setTimeout(timeout));
            return null;
        });
    }

    public byte[] getPageScreenshot(UUID uuid) {
        return run(() -> requirePage(uuid).screenshot());
    }

    public byte[] getScreenshot(UUID uuid, String selector) {
        return run(() -> {
            final ElementHandle elem = requirePage(uuid).querySelector(selector);
            if (elem == null) return null;
            return elem.screenshot();
        });
    }

    public Map<String, Map.Entry<String, String>> getPages() {
        return run(() -> {
            HashMap<String, Map.Entry<String, String>> map = new HashMap<>();
            pages.forEach((key, value) -> map.put(key.toString(), Map.entry(value.title(), value.url())));
            return map;
        });
    }

    public boolean closePage(UUID uuid) {
        return run(() -> {
            final Page remove = pages.remove(uuid);
            if (remove != null) {
                remove.close();
                return true;
            } else {
                return false;
            }
        });
    }

    @Override
    public void close() {
        run(() -> {
            pages.clear();
            browser.close();
            return null;
        });
    }
}
