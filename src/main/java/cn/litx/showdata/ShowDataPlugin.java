package cn.litx.showdata;

import cn.litx.showdata.extension.ShowEndpoint;
import cn.litx.showdata.extension.ShowGroup;
import cn.litx.showdata.extension.ShowRecord;
import cn.litx.showdata.extension.ShowType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import run.halo.app.extension.Scheme;
import run.halo.app.extension.SchemeManager;
import run.halo.app.extension.index.IndexSpecs;
import run.halo.app.plugin.BasePlugin;
import run.halo.app.plugin.PluginContext;

/**
 * Plugin entry point.
 *
 * <p>Registers the three custom models and all indexes used by the public API.
 * Index names are significant: Halo's sort implementation resolves
 * {@code Sort.Order.getProperty()} through the index name, so "spec.weight"
 * (not "weight") is the sort property used by the assembler.</p>
 */
@Slf4j
@Component
public class ShowDataPlugin extends BasePlugin {

    private final SchemeManager schemeManager;

    public ShowDataPlugin(PluginContext pluginContext, SchemeManager schemeManager) {
        super(pluginContext);
        this.schemeManager = schemeManager;
    }

    @Override
    public void start() {
        schemeManager.register(ShowType.class, specs ->
            specs.add(IndexSpecs.<ShowType, String>single("spec.slug", String.class)
                .indexFunc(type -> type.getSpec().getSlug())
                .unique(true)
                .nullable(false))
        );

        schemeManager.register(ShowGroup.class, specs ->
            specs.add(IndexSpecs.<ShowGroup, String>single("spec.displayName", String.class)
                .indexFunc(group -> group.getSpec().getDisplayName())
                .unique(true)
                .nullable(false))
        );

        schemeManager.register(ShowRecord.class, specs -> {
            specs.add(IndexSpecs.<ShowRecord, String>single("spec.typeSlug", String.class)
                .indexFunc(record -> record.getSpec().getTypeSlug()));
            // null means enabled; a plain Boolean index keeps the public filter indexable.
            specs.add(IndexSpecs.<ShowRecord, Boolean>single("spec.enabled", Boolean.class)
                .indexFunc(record -> !Boolean.FALSE.equals(record.getSpec().getEnabled())));
            // null sorts as 100 so records created outside the console still order predictably.
            specs.add(IndexSpecs.<ShowRecord, Integer>single("spec.weight", Integer.class)
                .indexFunc(record -> record.getSpec().getWeight() == null
                    ? 100 : record.getSpec().getWeight()));
        });

        schemeManager.register(ShowEndpoint.class, specs ->
            specs.add(IndexSpecs.<ShowEndpoint, String>single("spec.path", String.class)
                .indexFunc(endpoint -> endpoint.getSpec().getPath())
                .unique(true)
                .nullable(false))
        );

        log.info("Show Data plugin {} started", context.getName());
    }

    @Override
    public void stop() {
        schemeManager.unregister(Scheme.buildFromType(ShowEndpoint.class));
        schemeManager.unregister(Scheme.buildFromType(ShowGroup.class));
        schemeManager.unregister(Scheme.buildFromType(ShowRecord.class));
        schemeManager.unregister(Scheme.buildFromType(ShowType.class));
        log.info("Show Data plugin {} stopped", context.getName());
    }
}