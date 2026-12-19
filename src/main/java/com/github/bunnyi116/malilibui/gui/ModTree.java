package com.github.bunnyi116.malilibui.gui;

import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.registry.Registry;
import fi.dy.masa.malilib.util.data.ModInfo;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 2.0 左侧模组树的只读快照。
 * 模组列表来自两处：MaLiLib 的配置界面注册表，以及 ModMenu 入口点里所有
 * 返回 MaLiLib {@link GuiBase} 配置界面的模组（masa 系模组普遍走 ModMenu）。
 * 每个模组已访问过的 TAB 名称会被缓存，这样未打开的模组也能在树里展开显示分组。
 */
public final class ModTree {
    private static final Map<String, List<String>> TAB_CACHE = new LinkedHashMap<>();

    /** ModMenu 入口点收集结果缓存；模组集合运行期固定，只算一次，避免每帧构造界面。 */
    private static List<ModInfo> modMenuCache;

    /** modId -> 配置界面类名，用于按界面类去重；空串表示创建失败、回退 modId 去重。 */
    private static final Map<String, String> SCREEN_CLASS_CACHE = new LinkedHashMap<>();

    private ModTree() {
    }

    public static void cacheTabs(String modId, List<String> tabs) {
        if (modId == null || modId.isEmpty() || tabs == null || tabs.isEmpty()) {
            return;
        }

        TAB_CACHE.put(modId, List.copyOf(tabs));
    }

    public static List<String> tabsFor(String modId) {
        return TAB_CACHE.getOrDefault(modId, List.of());
    }

    public static List<ModEntry> snapshot() {
        Map<String, ModEntry> byId = new LinkedHashMap<>();

        var registry = Registry.CONFIG_SCREEN;

        if (registry != null) {
            for (ModInfo info : registry.getAllModsWithConfigScreens()) {
                if (info == null || info == ModInfo.NO_MOD) {
                    continue;
                }

                byId.put(info.modId(), new ModEntry(info, tabsFor(info.modId())));
            }
        }

        // MaLiLib 注册表只包含主动注册过、或打开过配置界面的模组；其余 masa 系
        // 模组（如 Tweelix / TweakMyClient / WuHuClient 等）通过 ModMenu 提供界面，
        // 会从这里补齐。已存在的 modId 不覆盖，保留 MaLiLib 原生条目。
        for (ModInfo info : collectFromModMenu()) {
            byId.putIfAbsent(info.modId(), new ModEntry(info, tabsFor(info.modId())));
        }

        // 同一个配置界面可能被多个 modId 暴露（多版本 jar 的外层 wrapper + 嵌套子模组，
        // 如 wuhuclient / wuhuclient-1_21_11，或 ommc 的 compat 入口）。按 modId 去重
        // 挡不住这种，会出现两条指向同一页面的条目。这里按 supplier 实际创建出的界面类
        // 再合并一次，只保留每个界面类的第一条（列表已按 modId 顺序，保留稳定的那个）。
        List<ModEntry> entries = new ArrayList<>(byId.values());
        Map<String, ModEntry> byScreenClass = new LinkedHashMap<>();

        for (ModEntry entry : entries) {
            String screenClass = screenClassOf(entry.info());

            if (screenClass == null) {
                // 拿不到界面类时退回 modId，至少保证原有去重行为。
                byScreenClass.putIfAbsent("id:" + entry.info().modId(), entry);
            } else {
                byScreenClass.putIfAbsent(screenClass, entry);
            }
        }

        List<ModEntry> deduped = new ArrayList<>(byScreenClass.values());
        deduped.sort(Comparator.comparing(entry -> entry.info().modName(), String.CASE_INSENSITIVE_ORDER));
        return deduped;
    }

    /**
     * 取该模组配置界面 supplier 实际创建出的类名，用作"同一页面"的去重键。
     * 只创建一次并缓存；创建失败返回 null，回退到 modId 去重。
     */
    private static String screenClassOf(ModInfo info) {
        String cached = SCREEN_CLASS_CACHE.get(info.modId());

        if (cached != null) {
            return cached.isEmpty() ? null : cached;
        }

        String className = null;

        try {
            Supplier<GuiBase> supplier = info.configScreenSupplier();

            if (supplier != null) {
                GuiBase screen = supplier.get();

                if (screen != null) {
                    className = screen.getClass().getName();
                }
            }
        } catch (Throwable ignored) {
            // 创建失败不能影响列表，退回 modId 去重。
        }

        SCREEN_CLASS_CACHE.put(info.modId(), className == null ? "" : className);
        return className;
    }

    /**
     * 通过 ModMenu 入口点收集所有返回 MaLiLib {@link GuiBase} 配置界面的模组。
     *
     * <p>全程反射，不引入 modmenu 编译期依赖：未安装 ModMenu 的版本（如 26.x）
     * 会在第一次调用时拿到空列表并缓存，行为与改动前一致。</p>
     */
    private static List<ModInfo> collectFromModMenu() {
        if (modMenuCache != null) {
            return modMenuCache;
        }

        List<ModInfo> result = new ArrayList<>();

        try {
            List<EntrypointContainer<Object>> containers =
                    FabricLoader.getInstance().getEntrypointContainers("modmenu", Object.class);

            for (EntrypointContainer<Object> container : containers) {
                ModContainer provider = container.getProvider();
                Object api = container.getEntrypoint();

                // 新版/常规：该模组自己的配置界面工厂。
                addFactory(result, provider, invokeNoArg(api, "getModConfigScreenFactory"));

                // 附加：为其他模组提供的配置界面工厂。
                addProvidedFactories(result, api);
            }
        } catch (Throwable ignored) {
            // 无 ModMenu 或入口点结构变化时，退回 MaLiLib 原生列表。
        }

        modMenuCache = List.copyOf(result);
        return modMenuCache;
    }

    private static void addProvidedFactories(List<ModInfo> result, Object api) {
        Object provided = invokeNoArg(api, "getProvidedConfigScreenFactories");

        if (!(provided instanceof Map<?, ?> map)) {
            return;
        }

        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String modId = String.valueOf(entry.getKey());
            ModContainer provider = FabricLoader.getInstance().getModContainer(modId).orElse(null);

            if (provider != null) {
                addFactory(result, provider, entry.getValue());
            }
        }
    }

    private static Object invokeNoArg(Object target, String methodName) {
        if (target == null) {
            return null;
        }

        for (Method method : target.getClass().getMethods()) {
            if (method.getName().equals(methodName) && method.getParameterCount() == 0) {
                try {
                    method.setAccessible(true);
                    return method.invoke(target);
                } catch (Throwable ignored) {
                    return null;
                }
            }
        }

        return null;
    }

    /** 只有能创建出 MaLiLib GuiBase 的工厂才算 masa 系配置界面。 */
    private static void addFactory(List<ModInfo> result, ModContainer provider, Object factory) {
        if (factory == null) {
            return;
        }

        try {
            Method create = findCreateMethod(factory);

            if (create == null) {
                return;
            }

            create.setAccessible(true);
            Object screen = create.invoke(factory, new Object[] { null });

            if (!(screen instanceof GuiBase)) {
                return;
            }

            String modId = provider.getMetadata().getId();
            String name = provider.getMetadata().getName();
            Supplier<GuiBase> supplier = () -> createGuiBase(create, factory);
            result.add(new ModInfo(modId, name, supplier));
        } catch (Throwable ignored) {
            // 单个工厂创建失败不影响其余模组。
        }
    }

    private static Method findCreateMethod(Object factory) {
        for (Method method : factory.getClass().getMethods()) {
            if (method.getName().equals("create") && method.getParameterCount() == 1) {
                return method;
            }
        }

        return null;
    }

    private static GuiBase createGuiBase(Method create, Object factory) {
        try {
            create.setAccessible(true);
            Object screen = create.invoke(factory, new Object[] { null });
            return screen instanceof GuiBase gui ? gui : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public record ModEntry(ModInfo info, List<String> tabs) {
    }
}