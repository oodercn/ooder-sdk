/**
 * $RCSfile: JarLoader.java,v $
 * $Revision: 1.0 $
 * $Date: 2025/08/25 $
 * <p>
 * Copyright (c) 2025 ooder.net
 * </p>
 * <p>
 * Company: ooder.net
 * </p>
 * <p>
 * License: MIT License
 * </p>
 */
package net.ooder.common.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Created by IntelliJ IDEA. User: zh Date: 2009-8-6 Time: 15:31:05 To change this template use File | Settings | File
 * Templates.
 */
public class JarLoader extends ClassLoader {
    private static final Logger logger = LoggerFactory.getLogger(JarLoader.class);

    /**
     * ★ P6(2026-10-17) ESB 扫描的**包前缀白名单**（可运行时覆盖）。
     *
     * <p><b>为什么要加</b>：{@code loadClasses} 原先对 jar 内<b>每一个</b> {@code .class} 条目都做
     * {@code defineClass}。而在 fat jar 部署形态下，被扫目录可达 256+ 个第三方 jar
     * （{@code lib/}、{@code -Dloader.path}、以及 codeAgent 重建的 {@code data/.compile-classpath}），
     * 逐个 defineClass 会把 CPU 打到 99% 并持续数分钟（线上实测复现两次，见
     * {@code _deploy/_jzss-start-p5-8200.sh} 注释），表现为"进程活着但长时间不监听端口"。</p>
     *
     * <p><b>为什么只扫这些前缀不丢功能</b>：扫描产出的唯一必须消费者是 ESB 注解解析
     * （{@code @EsbBeanAnnotation}/{@code @ClassMappingAnnotation}/{@code JDSListener}/{@code JDSCommand}/{@code Function}），
     * 这些注解全是 ooder 自有类型，携带者必然落在 {@code net/ooder/**} 或 {@code view/**}（生成代码）。
     * 其余消费者都不需要第三方框架类：
     * <ul>
     *   <li>类名索引（{@code EsbBeanFactory.initEsbBean}）——第三方类纯属浪费，且 {@code ClassUtility}
     *       索引未命中时仍会走 {@code Class.forName}/TCCL；</li>
     *   <li>class→JarLoader 反查（取 .java 源码）——只对业务类热替换有意义；</li>
     *   <li>{@code RepositoryManager.reload()} 对<b>每一个</b>类做 javassist {@code loadTableInfo}
     *       ——把 {@code org.springframework.*}/{@code io.r2dbc.*} 喂进去是纯负收益。</li>
     * </ul>
     * SPI 走标准 {@code ServiceLoader}、Spring bean 走 {@code @ComponentScan}，均不经此路径。</p>
     *
     * <p><b>兜底</b>：若某第三方 jar 确实打了 ooder 注解，用系统属性追加即可，无需改代码：
     * {@code -Dooder.esb.scan.include=net/ooder/,view/,com/yourbiz/}。</p>
     */
    private static final String SCAN_INCLUDE_RAW =
            System.getProperty("ooder.esb.scan.include", "").trim();

    /**
     * 实际生效的包含前缀。**空配置回落到默认值**（而不是"空 ⇒ 一个都不扫"）：
     * {@code "".split(",")} 得到 {@code [""]}，若不过滤空串会让 {@link #esbScannable} 恒 false，
     * 导致 ESB 完全扫不到类而静默失效 —— 那是比"扫得慢"严重得多的故障。
     */
    private static final String SCAN_INCLUDE =
            SCAN_INCLUDE_RAW.isEmpty() ? "net/ooder/,view/" : SCAN_INCLUDE_RAW;

    /** 条目是否属于 ESB 应扫描的业务包（默认 {@code net/ooder/} 与 {@code view/}）。 */
    private static boolean esbScannable(String entryName) {
        for (String prefix : SCAN_INCLUDE.split(",")) {
            String p = prefix.trim();
            if (!p.isEmpty() && entryName.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    private JarFile jarFile;

    private static Hashtable<String, Set<Class<?>>> classMaps = new Hashtable<String, Set<Class<?>>>();

    private static Map<String, JarEntry> javaSourceMaps = new HashMap<String, JarEntry>();

    private void setJarFile(JarFile jarFile) {
        this.jarFile = jarFile;
    }

    public JarLoader(ClassLoader parent) {
        super(parent);
    }

    public JarLoader(String jarPath) throws IOException {
        super(Thread.currentThread().getContextClassLoader());
        this.jarFile = new JarFile(jarPath);
    }

    public JarLoader(File jarFile) throws IOException {
        super(Thread.currentThread().getContextClassLoader());
        this.jarFile = new JarFile(jarFile);
    }

    public JarLoader(File jarFile, ClassLoader parent) throws IOException {
        super(parent);
        this.jarFile = new JarFile(jarFile);
    }

    public Set<Class<?>> getAllClassByPackage() throws IOException {
        return getClassByPackage("", false);
    }

    public Set<Class<?>> getAllClassByPackage(boolean reload) throws IOException {
        return getClassByPackage("", reload);
    }

    public Set<Class<?>> getClassByPackage(final String name) throws IOException {
        return getClassByPackage(name, false);
    }

    /**
     * 获取jar文件中的指定包名前缀的所有类
     *
     * @param name   包名前缀
     * @param reload 是否重加载
     * @return
     * @throws IOException
     */
    public Set<Class<?>> getClassByPackage(final String name, boolean reload) throws IOException {
        Set<Class<?>> classes = classMaps.get(this.jarFile.getName() + name);
        if (classes == null) {
            classes = loadClasses(name);
            classMaps.put(this.jarFile.getName() + name, classes);
        } else if (reload) {
            JarLoader loader = new JarLoader(this.getParent());
            loader.setJarFile(this.jarFile);
            classes = loader.loadClasses(name);
            classMaps.put(this.jarFile.getName() + name, classes);
        }
        return classes;
    }

    /**
     * 加载指定包前缀的所有类
     *
     * @param packageName 包名前缀
     * @return
     * @throws IOException
     */
    private Set<Class<?>> loadClasses(final String packageName) throws IOException {
        String tmpName = packageName.replace('.', '/');
        JarEntry entry = null;
        Enumeration<JarEntry> es = jarFile.entries();
        Set<Class<?>> classes = new HashSet<>();
        int defined = 0;   // ★ P6 统计
        int skipped = 0;   // ★ P6 统计
        while (es.hasMoreElements()) {
            entry = es.nextElement();
            String eName = entry.getName();
            // ★ P5(2026-10-16) 跳过"非类路径"条目：
            //   1) module-info.class —— JDK 9+ 起 jar 根部（或 META-INF/versions/<N>/ 下）可含模块描述符，
            //      其 ACC_MODULE 标志使 ClassLoader.defineClass 直接抛
            //      NoClassDefFoundError: module-info is not a class because access_flag ACC_MODULE is set。
            //   2) BOOT-INF/ 前缀 —— Spring Boot fat jar 内的业务类，名字形如
            //      BOOT-INF/classes/net/ooder/.../X.class，转成类名后与字节码内名不符，defineClass 抛
            //      NoClassDefFoundError: BOOT-INF/classes/... (wrong name: ...)。
            //      （JDS 的 ESB 扫描在 esbBean.path 为空时会把**当前目录下所有 jar** 递归纳入，
            //        包含 target/ 下的 Studio.jar 自身。）
            //   3) META-INF/ 前缀 —— 与业务无关的元数据区。
            //   这些 Error 不被 getClassByEntry 的 catch 捕获，会沿
            //   AbstractAnnotationtExpressionTempManager.initJar → EsbBeanFactory.init
            //   一路穿透导致启动失败（Boot 3.5 的依赖已大量 modular 化 / fat jar 形态，相较 Boot 2.7 更易触发）。
            if (eName.endsWith("module-info.class")
                    || eName.startsWith("BOOT-INF/")
                    || eName.startsWith("META-INF/")) {
                continue;
            }
            if (eName.endsWith(".class") && ("".equals(tmpName) || eName.startsWith(tmpName))
                    && esbScannable(eName)) {
                Class<?> c = getClassByEntry(entry);
                if (c != null) {
                    classes.add(c);
                    defined++;
                }
            } else if (eName.endsWith(".class") && ("".equals(tmpName) || eName.startsWith(tmpName))) {
                // ★ P6：非业务包前缀（org/springframework、io/r2dbc、com/atomikos、jakarta/** …）——
                //   不 defineClass，也不进任何下游集合（见类注释的三类消费者论证）。
                skipped++;
            }
        }
        // ★ P6 统计：便于线上核对"过滤到底拦掉了多少"，以及确认 ESB bean 量未变
        //   （下游用 EsbBeanFactory.init() end 的 bean 数 / 验收脚本核对）。
        if (skipped > 0 || logger.isDebugEnabled()) {
            logger.info("[JarLoader] P6 scan include={} jar={} define={} skipNonBusiness={}",
                    SCAN_INCLUDE, jarFile.getName(), defined, skipped);
        }
        return classes;
    }

    /**
     * 获取JAVA源码
     *
     * @return
     * @throws IOException
     */
    public byte[] loadJava(String className) throws IOException {
        String tmpName = className.replace('.', '/');
        byte[] bs = null;
        JarEntry entry = javaSourceMaps.get(className);
        if (entry != null) {
            bs = getEntryBytes(entry);
        } else {
            Enumeration<JarEntry> es = jarFile.entries();
            while (es.hasMoreElements()) {
                entry = es.nextElement();
                String eName = entry.getName();
                if (eName.endsWith(".java") && (eName.startsWith(tmpName))) {
                    bs = getEntryBytes(entry);
                    javaSourceMaps.put(className, entry);
                }
            }
        }
        return bs;
    }


    @Override
    public Class<?> loadClass(String name) throws ClassNotFoundException {

        Class c = null;
        try {
            c = super.loadClass(name);

        } catch (Throwable t) {
            // System.out.println(t.getMessage() + "[class name =" + name + "]");
        }

        return ClassUtility.loadClass(name);
    }

    /**
     * 从jar内容生成class
     *
     * @param entry
     * @return
     * @throws IOException
     */
    private Class getClassByEntry(JarEntry entry) throws IOException {
        String name = entry.getName();
        name = name.replace('/', '.');
        if (name.endsWith(".class")) {
            name = name.substring(0, name.length() - ".class".length());
        }

        Class c = null;
        try {
            c = super.loadClass(name);

        } catch (Throwable t) {
            // System.out.println(t.getMessage() + "[class name =" + name + "]");


        }
        if (c == null) {

            byte[] bs = getEntryBytes(entry);
            try {
                c = super.defineClass(name, bs, 0, bs.length);
            } catch (Throwable ee) {
                // ★ P5(2026-10-16) 由 Exception 放宽为 Throwable：
                //   defineClass 在链接期抛的是 NoClassDefFoundError（Error），例如第三方 jar 内
                //   shadow 包（如 aspectjweaver 的 `aj/org/objectweb/asm/**`）父类解析失败时会抛
                //   `NoClassDefFoundError: aj/org/objectweb/asm/tree/MethodNode`。
                //   原 catch(Exception) 接不住，导致**单个条目**的失败中断整个 JarLoader 扫描，
                //   进而沿 EsbBeanFactory.init 传播为启动失败。此处按"条目级失败不影响整包扫描"处理。
                ee.printStackTrace();
            }

        }
        return c;
    }

    /**
     * 取得jar内容数据
     *
     * @param entry
     * @return
     * @throws IOException
     */
    private byte[] getEntryBytes(JarEntry entry) throws IOException {
        InputStream is = jarFile.getInputStream(entry);
        ByteArrayOutputStream bos = new ByteArrayOutputStream(is.available());
        int c = 0;
        byte[] buff = new byte[10240];
        while ((c = is.read(buff)) > 0) {
            bos.write(buff, 0, c);
        }
        is.close();
        return bos.toByteArray();
    }

    @Override
    public Class findClass(String name) throws ClassNotFoundException {

        Class clazz = null;
        try {
            clazz = loadClass(name);
        } catch (ClassNotFoundException e) {
        }

        if (clazz.getPackage() == null) {
            String packageName = name.substring(0, name.lastIndexOf("."));
            definePackage(packageName, "ESDDynPackage", "1.0.0", "ESD", null, null, null, null);
        }
        return clazz;

    }

}
