package xyz.zcraft.asteroid.contoller;

import com.google.gson.*;
import com.microsoft.playwright.Response;
import io.javalin.http.Context;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.NotNull;
import xyz.zcraft.asteroid.browser.BrowserInstance;
import xyz.zcraft.asteroid.browser.BrowserService;
import xyz.zcraft.asteroid.exception.ApiException;
import xyz.zcraft.asteroid.network.ErrorCode;
import xyz.zcraft.asteroid.util.CosService;
import xyz.zcraft.asteroid.util.UploadedImage;

import java.net.URI;
import java.util.*;

import static xyz.zcraft.asteroid.util.RequestUtil.*;

public class BrowserUseController {
    private final static Logger LOG = LogManager.getLogger(BrowserUseController.class);
    private final static Gson GSON = new Gson();
    private final BrowserService browserService;
    private final CosService cosService;

    public BrowserUseController(BrowserService browserService, CosService cos) {
        this.browserService = browserService;
        this.cosService = cos;
    }

    private static UUID parseUuid(Context ctx, String name) {
        try {
            return UUID.fromString(requirePathString(ctx, name));
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Invalid " + name);
        }
    }

    public void createBrowser(Context ctx) {
        final BrowserInstance browser = browserService.createBrowser();
        putResult(ctx, "browser_uuid", browser.getUuid().toString());
    }

    public void closeBrowser(Context ctx) {
        final UUID uuid = parseUuid(ctx, "browserUuid");
        browserService.closeBrowser(uuid);
        putResult(ctx, "browser_uuid", uuid.toString());
    }

    public void createPage(Context ctx) {
        final UUID uuid = parseUuid(ctx, "browserUuid");
        final BrowserInstance browser = browserService.getBrowser(uuid);
        final UUID page = browser.createPage();
        putResult(ctx, "page_uuid", page.toString());
    }

    public void closePage(Context ctx) {
        final UUID uuid = parseUuid(ctx, "browserUuid");
        final UUID pageUuid = parseUuid(ctx, "pageUuid");
        final BrowserInstance browser = browserService.getBrowser(uuid);
        final boolean success = browser.closePage(pageUuid);
        putResult(ctx, Map.of(
                "page_uuid", pageUuid.toString(),
                "success", success
        ));
    }

    public void getPages(Context ctx) {
        final UUID uuid = parseUuid(ctx, "browserUuid");
        final BrowserInstance browser = browserService.getBrowser(uuid);
        final Map<String, Map.Entry<String, String>> pages = browser.getPages();
        JsonObject jsonObject = new JsonObject();
        pages.forEach((key, value) -> {
            JsonObject obj = new JsonObject();
            obj.addProperty("title", value.getKey());
            obj.addProperty("url", value.getValue());
            jsonObject.add(key, obj);
        });
        putResult(ctx, jsonObject);
    }

    public void getPageContent(Context ctx) {
        final UUID uuid = parseUuid(ctx, "browserUuid");
        final UUID pageUuid = parseUuid(ctx, "pageUuid");
        final boolean purify = optionalBoolean(ctx, "purify", true);
        final BrowserInstance browser = browserService.getBrowser(uuid);
        final String selector = optionalString(ctx, "selector");
        if (selector != null && !selector.isBlank()) {
            putResult(ctx, "result", browser.getPageContent(pageUuid, selector, purify));
        } else {
            putResult(ctx, "result", browser.getPageContent(pageUuid, purify));
        }
    }

    public void evalPage(Context ctx) {
        final EvalRequest request;
        try {
            request = GSON.fromJson(JsonParser.parseString(ctx.body()), EvalRequest.class);
        } catch (JsonParseException e) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Invalid JSON body");
        }

        if (request == null || request.expr() == null) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT);
        }

        final UUID uuid = parseUuid(ctx, "browserUuid");
        final UUID pageUuid = parseUuid(ctx, "pageUuid");
        final BrowserInstance browser = browserService.getBrowser(uuid);
        final Object result = browser.pageEval(pageUuid, request.expr());

        putResult(ctx, result);
    }

    public void navigatePage(Context ctx) {
        final NavigateRequest navigateRequest;
        try {
            final JsonElement jsonElement = JsonParser.parseString(ctx.body());
            navigateRequest = GSON.fromJson(jsonElement, NavigateRequest.class);
        } catch (JsonParseException e) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Invalid JSON body");
        }

        if (navigateRequest == null || navigateRequest.url() == null || navigateRequest.url().isBlank()) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT);
        }

        final URI uri;
        try {
            uri = URI.create(navigateRequest.url().trim());
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Invalid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new ApiException(ErrorCode.ILLEGAL_ARGUMENT, "Only http and https URLs are allowed");
        }

        final UUID uuid = parseUuid(ctx, "browserUuid");
        final UUID pageUuid = parseUuid(ctx, "pageUuid");
        final BrowserInstance browser = browserService.getBrowser(uuid);
        final Response response = browser.navigatePage(pageUuid, uri.toString());

        Map<String, Object> result = new HashMap<>();
        if (response != null) {
            result.put("ok", response.ok());
            result.put("status", response.status());
            result.put("statusText", response.statusText() == null ? "" : response.statusText());
            result.put("allHeaders", response.allHeaders() == null ? Map.of() : response.allHeaders());
        } else {
            result.put("ok", false);
            result.put("status", 0);
            result.put("statusText", "");
            result.put("allHeaders", Map.of());
        }
        putResult(ctx, result);
    }

    public void waitForPage(Context ctx) {
        final int timeout = requirePositiveInt(ctx, "timeout");
        final UUID uuid = parseUuid(ctx, "browserUuid");
        final UUID pageUuid = parseUuid(ctx, "pageUuid");
        final BrowserInstance browser = browserService.getBrowser(uuid);
        browser.waitForPage(pageUuid, timeout);
        putResult(ctx, "page_uuid", pageUuid.toString());
    }

    public void getPageScreenshot(@NotNull Context ctx) {
        final UUID uuid = parseUuid(ctx, "browserUuid");
        final UUID pageUuid = parseUuid(ctx, "pageUuid");
        final boolean url = optionalBoolean(ctx, "url", false);
        final String selector = optionalString(ctx, "selector");
        final BrowserInstance browser = browserService.getBrowser(uuid);
        final byte[] pageScreenshot = selector == null
                ? browser.getPageScreenshot(pageUuid)
                : browser.getScreenshot(pageUuid, selector);

        if (pageScreenshot == null) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }

        if (url) {
            final UploadedImage uploadedImage = cosService.uploadImage(pageScreenshot);
            putResult(ctx, Map.of("url", uploadedImage.url()));
        } else {
            final String base64 = Base64.getEncoder().encodeToString(pageScreenshot);
            putResult(ctx, base64);
        }
    }

    public record NavigateRequest(String url) {
    }

    public record EvalRequest(String expr) {
    }
}
