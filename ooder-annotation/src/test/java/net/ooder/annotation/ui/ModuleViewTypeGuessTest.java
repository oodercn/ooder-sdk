package net.ooder.annotation.ui;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ModuleViewType.guessFromComponentStructure 逻辑覆盖测试")
public class ModuleViewTypeGuessTest {

    @Nested
    @DisplayName("LAYOUT + navChildType 组合")
    class LayoutNavChildTests {

        @Test
        @DisplayName("LAYOUT+TREEVIEW → NAVTREECONFIG")
        void testLayoutTreeView() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.TREEVIEW);
            assertEquals(ModuleViewType.NAVTREECONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+GALLERY → NAVGALLERYCONFIG")
        void testLayoutGallery() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.GALLERY);
            assertEquals(ModuleViewType.NAVGALLERYCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+FOLDINGTABS → NAVFOLDINGTABSCONFIG")
        void testLayoutFoldingTabs() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.FOLDINGTABS);
            assertEquals(ModuleViewType.NAVFOLDINGTABSCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+TABS → NAVTABSCONFIG")
        void testLayoutTabs() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.TABS);
            assertEquals(ModuleViewType.NAVTABSCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+BUTTONLAYOUT → NAVBUTTONLAYOUTCONFIG")
        void testLayoutButtonLayout() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.BUTTONLAYOUT);
            assertEquals(ModuleViewType.NAVBUTTONLAYOUTCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+BUTTONVIEWS → NAVBUTTONVIEWSCONFIG")
        void testLayoutButtonViews() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.BUTTONVIEWS);
            assertEquals(ModuleViewType.NAVBUTTONVIEWSCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+STACKS → NAVSTACKSCONFIG")
        void testLayoutStacks() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.STACKS);
            assertEquals(ModuleViewType.NAVSTACKSCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+MENUBAR → NAVMENUBARCONFIG")
        void testLayoutMenuBar() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.MENUBAR);
            assertEquals(ModuleViewType.NAVMENUBARCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+GROUP → GROUPCONFIG")
        void testLayoutGroup() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.GROUP);
            assertEquals(ModuleViewType.GROUPCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+TREEGRID → GRIDCONFIG")
        void testLayoutTreeGrid() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.TREEGRID);
            assertEquals(ModuleViewType.GRIDCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+INPUT → LAYOUTCONFIG (default)")
        void testLayoutInput() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, ComponentType.INPUT);
            assertEquals(ModuleViewType.LAYOUTCONFIG, result);
        }

        @Test
        @DisplayName("LAYOUT+null → getModuleViewByCom降级")
        void testLayoutNull() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.LAYOUT, null);
            assertEquals(ModuleViewType.LAYOUTCONFIG, result);
        }
    }

    @Nested
    @DisplayName("BLOCK + navChildType 组合")
    class BlockNavChildTests {

        @Test
        @DisplayName("BLOCK+TREEVIEW → NAVTREECONFIG")
        void testBlockTreeView() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.BLOCK, ComponentType.TREEVIEW);
            assertEquals(ModuleViewType.NAVTREECONFIG, result);
        }

        @Test
        @DisplayName("BLOCK+GALLERY → NAVGALLERYCONFIG")
        void testBlockGallery() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.BLOCK, ComponentType.GALLERY);
            assertEquals(ModuleViewType.NAVGALLERYCONFIG, result);
        }

        @Test
        @DisplayName("BLOCK+MENUBAR → NAVMENUBARCONFIG")
        void testBlockMenuBar() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.BLOCK, ComponentType.MENUBAR);
            assertEquals(ModuleViewType.NAVMENUBARCONFIG, result);
        }

        @Test
        @DisplayName("BLOCK+INPUT → BLOCKCONFIG (default)")
        void testBlockInput() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.BLOCK, ComponentType.INPUT);
            assertEquals(ModuleViewType.BLOCKCONFIG, result);
        }

        @Test
        @DisplayName("BLOCK+null → getModuleViewByCom降级")
        void testBlockNull() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.BLOCK, null);
            assertEquals(ModuleViewType.BLOCKCONFIG, result);
        }
    }

    @Nested
    @DisplayName("独立topType映射")
    class StandaloneTopTypeTests {

        @Test
        @DisplayName("TREEVIEW → TREECONFIG")
        void testTreeView() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.TREEVIEW, null);
            assertEquals(ModuleViewType.TREECONFIG, result);
        }

        @Test
        @DisplayName("TREEGRID → GRIDCONFIG")
        void testTreeGrid() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.TREEGRID, null);
            assertEquals(ModuleViewType.GRIDCONFIG, result);
        }

        @Test
        @DisplayName("FORMLAYOUT → FORMCONFIG")
        void testFormLayout() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.FORMLAYOUT, null);
            assertEquals(ModuleViewType.FORMCONFIG, result);
        }

        @Test
        @DisplayName("ECHARTS → ECHARTCONFIG")
        void testECharts() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.ECHARTS, null);
            assertEquals(ModuleViewType.ECHARTCONFIG, result);
        }

        @Test
        @DisplayName("SVGPAPER → SVGPAPERCONFIG")
        void testSvgPaper() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.SVGPAPER, null);
            assertEquals(ModuleViewType.SVGPAPERCONFIG, result);
        }

        @Test
        @DisplayName("GALLERY → GALLERYCONFIG")
        void testGallery() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.GALLERY, null);
            assertEquals(ModuleViewType.GALLERYCONFIG, result);
        }
    }

    @Nested
    @DisplayName("null安全与降级")
    class NullSafetyTests {

        @Test
        @DisplayName("topType=null → NONE")
        void testNullTopType() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(null, null);
            assertEquals(ModuleViewType.NONE, result);
        }

        @Test
        @DisplayName("topType=DIALOG → getModuleViewByCom降级")
        void testDialogFallback() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.DIALOG, null);
            assertNotNull(result, "DIALOG should not return null");
        }

        @Test
        @DisplayName("topType=BUTTON → getModuleViewByCom降级")
        void testButtonFallback() {
            ModuleViewType result = ModuleViewType.guessFromComponentStructure(
                ComponentType.BUTTON, null);
            assertNotNull(result, "BUTTON should not return null");
        }
    }

    @Nested
    @DisplayName("NONE降级验证")
    class NoneFallbackTests {

        @Test
        @DisplayName("getModuleViewByCom(DIALOG) 返回NONE，guessFromComponentStructure也返回NONE，由调用方降级")
        void testDialogNoneFallback() {
            ModuleViewType directResult = ModuleViewType.getModuleViewByCom(ComponentType.DIALOG);
            ModuleViewType guessResult = ModuleViewType.guessFromComponentStructure(
                ComponentType.DIALOG, null);
            assertEquals(ModuleViewType.NONE, directResult, "getModuleViewByCom(DIALOG) should return NONE");
            assertEquals(ModuleViewType.NONE, guessResult,
                "guessFromComponentStructure(DIALOG) should return NONE, caller handles fallback");
        }
    }

    static void assertNotEquals(Object unexpected, Object actual, String message) {
        if (unexpected.equals(actual)) {
            fail(message + " - expected not equal but was: " + actual);
        }
    }
}
