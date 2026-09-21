package com.observability.insight;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.AutowiredAnnotationBeanPostProcessor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * insight 包 Spring 装配守卫（对应设计 §8 I-26）。
 *
 * ★ 这个测试要防的是一类**单测完全遮不住**的失败：
 *   `InsightSnapshotService` 同时有生产构造器（3 参）与测试构造器（4 参带 Clock），
 *   两个构造器都没有 `@Autowired` 时，Spring 在「多构造器且无注解」的情况下会
 *   放弃候选、走 `instantiateBean` 去找**无参构造器**；该类没有无参构造器，于是抛
 *   `NoSuchMethodException: <init>()` / `No default constructor found`，**整个应用起不来**。
 *
 *   而当时 9 项 service 单测（手工 `new`）＋ 7 项 standalone MockMvc 契约测试**全绿** ——
 *   两者都不经过 Spring 容器的构造器选择。教训：
 *   **「单测绿」与「应用能启动」是两件事，必须有一条按容器规则校验的用例。**
 *
 * 本测试三层，全部零外部依赖（不需要 DB/Redis/真实 MetricsQueryService）：
 *   1. {@link #multiConstructorComponentsMustDeclareAutowired()} —— 契约层：多构造器必须显式 @Autowired；
 *   2. {@link #containerCanChooseAConstructorForEveryInsightComponent()} —— 判据层：
 *      用 Spring 自己的 {@link AutowiredAnnotationBeanPostProcessor#determineCandidateConstructors}
 *      复刻「选得出候选，或退得到无参构造器」这一真实分支，正是生产失败的条件；
 *   3. {@link #ruleRegistryIsInstantiableByARealContainer()} —— 端到端层：无依赖组件真跑一次容器装配。
 *
 * 注：不在这里用 Mockito mock 去喂真实容器 —— mock 会 override 依赖类的 `@Autowired`
 * 方法（如 `MetricsQueryService.configureGovernedMetricPorts`），被后处理器扫到后
 * 转而索要 `MetricQueryPort`/`MetricAggRepository`，为让脚手架过关就得不断补 mock，
 * 反而把测试变成对 mock 链的维护。
 */
class InsightSpringWiringTest {

    private static final String PKG = "com.observability.insight";

    /** 反射扫描本包已编译的 Spring 组件（不依赖组件扫描，只读 class 文件）。 */
    private static List<Class<?>> springComponents() throws Exception {
        Path pkgDir = Paths.get(InsightSnapshotService.class.getProtectionDomain()
                        .getCodeSource().getLocation().toURI())
                .resolve(PKG.replace('.', '/'));
        List<Class<?>> found = new ArrayList<>();
        try (Stream<Path> files = Files.list(pkgDir)) {
            for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".class")).toList()) {
                String simple = file.getFileName().toString();
                simple = simple.substring(0, simple.length() - ".class".length());
                if (simple.contains("$")) {
                    continue;
                }
                Class<?> candidate = Class.forName(PKG + "." + simple);
                if (isSpringComponent(candidate)) {
                    found.add(candidate);
                }
            }
        }
        return found;
    }

    private static boolean isSpringComponent(Class<?> c) {
        return c.isAnnotationPresent(Service.class)
                || c.isAnnotationPresent(Component.class)
                || c.isAnnotationPresent(Repository.class)
                || c.isAnnotationPresent(RestController.class);
    }

    @Test
    @DisplayName("多构造器的 Spring 组件必须显式标注 @Autowired，否则容器选不出构造函数（I-26）")
    void multiConstructorComponentsMustDeclareAutowired() throws Exception {
        List<Class<?>> components = springComponents();
        assertThat(components)
                .as("insight 包应至少扫到一个 Spring 组件，否则本守卫形同虚设")
                .isNotEmpty();

        List<String> offenders = violationsOf(components);
        assertThat(offenders)
                .as("以下组件会让应用启动期抛出 No default constructor found：%s", offenders)
                .isEmpty();
    }

    @Test
    @DisplayName("判据层：容器必须能为每个 insight 组件选出构造函数（复刻启动期真实分支）")
    void containerCanChooseAConstructorForEveryInsightComponent() throws Exception {
        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
        AutowiredAnnotationBeanPostProcessor processor = new AutowiredAnnotationBeanPostProcessor();
        processor.setBeanFactory(beanFactory);
        beanFactory.addBeanPostProcessor(processor);

        List<String> offenders = new ArrayList<>();
        for (Class<?> component : springComponents()) {
            // ★ 接口型组件（如 Spring Data 的 `@Repository` 接口）由 JDK 动态代理实现，
            //   本身没有构造器可"选"。原先不区分接口会把它们判成违规 —— 属**假警报**：
            //   一旦往本包新增第一个 repository 接口，这条守卫就会红，而应用其实起得来。
            //   本条修正由 `InsightFindingAuditRepository` 的引入暴露（它最终按全仓约定
            //   落在了 com.observability.repository，但假警报的根因仍在，必须修掉）。
            if (component.isInterface() || Modifier.isAbstract(component.getModifiers())) {
                continue;
            }
            // 分支 A：@Autowired 候选（或唯一构造器）
            Constructor<?>[] candidates =
                    processor.determineCandidateConstructors(component, component.getSimpleName());
            boolean hasCandidate = candidates != null && candidates.length > 0;
            // 分支 B：候选为空时，容器退化为找 public 无参构造器
            boolean hasVisibleNoArg = Stream.of(component.getDeclaredConstructors())
                    .anyMatch(c -> c.getParameterCount() == 0 && !Modifier.isPrivate(c.getModifiers()));
            if (!hasCandidate && !hasVisibleNoArg) {
                offenders.add(component.getSimpleName());
            }
        }

        assertThat(offenders)
                .as("这些组件既无可选构造器候选、又无无参构造器，启动期必抛 NoSuchMethodException：%s", offenders)
                .isEmpty();
    }

    @Test
    @DisplayName("守卫本身有效：能逮住违规样本，且不误报合规类（否则就是恒绿的假守卫）")
    void theGuardItselfFlagsViolationsAndSparesCompliantClasses() {
        List<String> offenders = violationsOf(List.of(
                MultiConstructorWithoutAutowired.class,   // 应被判违规
                SingleConstructor.class,                  // 应放行
                MultiConstructorWithAutowired.class));    // 应放行

        assertThat(offenders).hasSize(1);
        assertThat(offenders.get(0)).contains(MultiConstructorWithoutAutowired.class.getSimpleName());
    }

    @Test
    @DisplayName("无依赖组件能真跑一次容器装配（InsightRuleRegistry 不靠「碰巧有无参构造器」）")
    void ruleRegistryIsInstantiableByARealContainer() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(InsightRuleRegistry.class);
            ctx.refresh();
            assertThat(ctx.getBean(InsightRuleRegistry.class)).isNotNull();
            assertThat(ctx.getBean(InsightRuleRegistry.class).judgedCount()).isPositive();
        }
    }

    /** 构造器契约检查：多构造器且无 @Autowired ⇒ 违规；@Autowired 多于一个 ⇒ 违规。 */
    private static List<String> violationsOf(List<Class<?>> components) {
        List<String> offenders = new ArrayList<>();
        for (Class<?> component : components) {
            Constructor<?>[] ctors = component.getDeclaredConstructors();
            long autowired = Stream.of(ctors)
                    .filter(c -> c.isAnnotationPresent(Autowired.class))
                    .count();
            if (ctors.length > 1 && autowired == 0) {
                offenders.add(component.getSimpleName() + " 有 " + ctors.length + " 个构造器但没有 @Autowired");
            }
            if (autowired > 1) {
                offenders.add(component.getSimpleName() + " 有 " + autowired + " 个 @Autowired 构造器，容器无法选择");
            }
        }
        return offenders;
    }

    // ---- 以下三个嵌套样本类只服务于「守卫有效性」元测试，不参与容器装配 ----

    static class MultiConstructorWithoutAutowired {
        MultiConstructorWithoutAutowired() {
        }

        MultiConstructorWithoutAutowired(String ignored) {
        }
    }

    static class SingleConstructor {
        SingleConstructor() {
        }
    }

    static class MultiConstructorWithAutowired {
        @Autowired
        MultiConstructorWithAutowired() {
        }

        MultiConstructorWithAutowired(String ignored) {
        }
    }
}
