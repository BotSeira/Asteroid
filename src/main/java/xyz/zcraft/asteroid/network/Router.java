package xyz.zcraft.asteroid.network;

import com.google.gson.Gson;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import xyz.zcraft.asteroid.browser.BrowserService;
import xyz.zcraft.asteroid.config.AppConfig;
import xyz.zcraft.asteroid.contoller.*;
import xyz.zcraft.asteroid.util.CosService;
import xyz.zcraft.asteroid.util.TemplateRenderer;

public class Router {
    private static final Logger LOG = LogManager.getLogger(Router.class);
    private static final Gson GSON = new Gson();
    public final AppConfig conf;

    final MinecraftController minecraftController;
    final NcmController ncmController;
    final MiscController miscController;
    final BraveSearchController braveSearchController;
    final BrowserUseController browserUseController;
    final GachaController gachaController;
    final MarketController marketController;
    final CosService cos;
    final BrowserService browserService;
    final TemplateController templateController;
    final TemplateRenderer renderer = new TemplateRenderer();

    public Router(AppConfig conf) {
        this.conf = conf;

        CosService cosInit = null;
        BrowserService browserInit = null;
        TemplateController templateInit = null;
        MarketController marketInit = null;
        try {
            cosInit = new CosService(conf.cos());
            browserInit = new BrowserService(conf.browser().proxy());
            templateInit = new TemplateController(cosInit);

            this.cos = cosInit;
            this.browserService = browserInit;
            this.templateController = templateInit;
            this.minecraftController = new MinecraftController();
            this.ncmController = new NcmController();
            this.braveSearchController = new BraveSearchController(conf.braveSearch());
            this.browserUseController = new BrowserUseController(browserService, cos);
            this.gachaController = new GachaController(browserService, conf.gacha());
            marketInit = new MarketController(conf.gacha(), renderer);
            this.marketController = marketInit;
            this.miscController = new MiscController(renderer);
        } catch (RuntimeException e) {
            if (marketInit != null) marketInit.close();
            else renderer.close();
            if (templateInit != null) templateInit.close();
            if (browserInit != null) browserInit.close();
            if (cosInit != null) cosInit.close();
            throw e;
        }

        LOG.info("Router created");
    }
}
