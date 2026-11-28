ood.Class("ood.UI.TreeView", "ood.UI.TreeBar", {
    Initialize: function () {
        this.addTemplateKeys(['IMAGE']);
        var t = this.getTemplate();
        var n = t.$submap.items.ITEM.BAR.ITEMICON;
        n.$fonticon = '{_fi_cls_file}';
        this.setTemplate(t);
    },

    Instance: {

        iniProp: {
            animCollapse: true,
            items: [
                {
                    id: 'node1', sub: [
                        {id: 'node12', imageClass: "ri-image-line"}
                    ]
                }, {
                    id: 'node2',
                    initFold: false
                }]
        },

        // Modern feature: Set theme

        // Get current theme


        // Modern initialization trigger
        // Toggle dark mode

        // Responsive layout adjustment with theme awareness

        // Enhanced accessibility support with keyboard navigation
    },

    Static: {
        Appearances: {
            ITEMS: {
                'padding': '0',
                transition: 'all var(--transition-normal)'
            },
            ITEM: {
                'white-space': 'nowrap',
                position: 'relative',
                'line-height': 1.22,
                overflow: 'hidden',
                transition: 'all 0.2s ease',
                'color': 'var(--ood-treeview-text)',
                'padding-left': 'var(--ood-treeview-indent)'
            },


            BOX: {
                left: '0em',
                overflow: 'auto',
                position: 'relative',
                'background-color': 'var(--ood-treeview-bg)',
                'border': 'var(--ood-treeview-border)',
                'border-radius': '0.25rem',
                transition: 'all 0.3s ease'
            },


            // Hover and selected states
            'ITEM-hover': {
                'background-color': 'var(--ood-treeview-item-hover)'
            },
            'ITEM-checked': {
                'background-color': 'var(--ood-treeview-item-selected)'
            }
        },
        Behaviors: {
            MARK: {
                onClick: function (profile, e, src) {
                    profile.box._onclickbar(profile, e, ood.use(src).parent().xid());
                    return false;
                }
            },
            ITEMICON: {
                onClick: function (profile, e, src) {
                    profile.box._onclickbar(profile, e, ood.use(src).parent().xid());
                    return false;
                }
            }
        },
        DataModel: {
            // Modern properties
            theme: {
                ini: 'dark',
                caption: ood.getResText("DataModel.theme") || "主题",
                listbox: ['light', 'dark', 'high-contrast'],
                action: function (value) {
                    this.boxing().setTheme(value);
                }
            }
                }
            },

            expression: {
                ini: '',
                caption: ood.getResText("DataModel.expression") || "表达式",
                action: function () {
                }
            },
            $subMargin: {
                ini: 1.8,
                caption: ood.getResText("DataModel.subMargin") || "子项边距"
            },
            group: {
                ini: null,
                caption: ood.getResText("DataModel.group") || "分组"
            },
            noIcon: {
                ini: false,
                caption: ood.getResText("DataModel.noIcon") || "无图标",
                action: function (v) {
                    this.getSubNode("ITEMICON", true).css('display', v ? 'none' : '');
                }
            },
            iconColors: {
                ini: null,
                caption: ood.getResText("DataModel.iconColors") || "图标颜色列表"
            },
            fontColors: {
                ini: null,
                caption: ood.getResText("DataModel.fontColors") || "字体颜色列表"
            },
            itemColors: {
                ini: null,
                caption: ood.getResText("DataModel.itemColors") || "项目颜色列表"
            },
            autoFontColor: {
                ini: false,
                caption: ood.getResText("DataModel.autoFontColor") || "自动字体颜色",
                action: function () {
                    this.boxing().refresh();
                }
            },
            autoIconColor: {
                ini: false,
                caption: ood.getResText("DataModel.autoIconColor") || "自动图标颜色",
                action: function () {
                    this.boxing().refresh();
                }
            },
            autoItemColor: {
                ini: false,
                caption: ood.getResText("DataModel.autoItemColor") || "自动项目颜色",
                action: function () {
                    this.boxing().refresh();
                }
            },
            tabindex: {
                ini: 0,
                caption: ood.getResText("DataModel.tabindex") || "Tab索引"
            }
        },
        _prepareData: function (profile) {
            var data = arguments.callee.upper.call(this, profile), ns = this, p = profile.properties;
            return data;
        },

        _prepareItem: function (profile, item, oitem, pid, index, len) {
            var p = profile.properties,
                map1 = profile.ItemIdMapSubSerialId,
                map2 = profile.SubSerialIdMapItem,
                pnode = profile.getItemByItemId(pid),
                prop = {},
                pitem;
            if (item.fiCheck) {
                item._fi_check = item.fiCheck;
            } else {
                item._fi_check = 'ood-uicmd-check';
            }

            if (pnode) {
                prop.autoIconColor = pnode.autoIconColor ? pnode.autoIconColor : p.autoIconColor;
                prop.autoFontColor = pnode.autoFontColor ? pnode.autoFontColor : p.autoFontColor;
                prop.autoItemColor = pnode.autoItemColor ? pnode.autoItemColor : p.autoItemColor;
            }
            profile.boxing()._autoColor(item, index, prop);
            if (pid) {
                oitem._pid = pid;
                if (pitem = map2[map1[pid]]) {
                    oitem._deep = pitem._deep + 1;
                    item.rulerStyle = 'width:' + (oitem._deep * p.$subMargin) + 'em;';
                    // for the last one
                    item._fi_togglemark = item.sub ? ('ood-uicmd-toggle' + (item._checked ? '-checked' : '')) : (p.togglePlaceholder ? 'ood-uicmd-empty' : 'ood-uicmd-none');
                }
            } else {
                oitem._deep = 0;
                item.rulerStyle = '';
                item.innerIcons = '';
                item._fi_togglemark = item.sub ? ('ood-uicmd-toggle' + (item._checked ? '-checked' : '')) : (p.togglePlaceholder ? 'ood-uicmd-empty' : 'ood-uicmd-none');
            }
            // show image
            item.imageDisplay = (item.noIcon || p.noIcon) ? "display:none;" : "";
            //
            item.cls_fold = item.sub ? profile.getClass('BAR', '-fold') : '';

            if (!(item.imageClass || item.image || item.iconFontCode))
                item._fi_cls_file = 'ood-icon-file' + (item.sub ? ' ood-icon-file-fold' : '');

            item._fi_optClass = p.optBtn;

            item.disabled = item.disabled ? 'ood-ui-disabled' : '';
            item._itemDisplay = item.hidden ? 'display:none;' : '';

            item.mark2Display = ('showMark' in item) ? (item.showMark ? '' : 'display:none;') : ((p.selMode == 'singlecheckbox' && !item.sub) || p.selMode == 'multibycheckbox') ? '' : 'display:none;';
            //          item.mark2Display = ('showMark' in item)?(item.showMark?'':'display:none;'):(p.selMode=='multi'||p.selMode == 'single'||p.selMode=='multibycheckbox')?'':'display:none;';

            item._tabindex = p.tabindex;
            this._prepareCmds(profile, item);

            if (item.type == 'split') {
                item._split = 'ood-uitem-split';
                item._splitstyle = 'margin-left:' + (oitem._deep * p.$subMargin) + 'em;';
                item._ruleDisplay = item._ltagDisplay = item._tglDisplay = item._rtagDisplay = item.imageDisplay = item.mark2Display = item._capDisplay = item._extraDisplay = item._optDisplay = 'display:none;';
            }
        },
        _tofold: function (profile, item, pid) {
            var cls = profile.getClass('IMAGE');
            profile.getSubNodeByItemId('BAR', pid).addClass(profile.getClass('BAR', '-fold'));
            profile.getSubNodeByItemId('TOGGLE', pid).replaceClass(new RegExp("\\b" + cls + "-path([-\\w]+)\\b"), cls + '-fold$1');
        },



    }
});
