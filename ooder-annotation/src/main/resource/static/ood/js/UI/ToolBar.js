ood.Class("ood.UI.ToolBar", ["ood.UI", "ood.absList"], {
    Instance: {
        // 添加 iniProp 对象来存储默认值
        iniProp: {
            items: [
                {
                    "id": "common",
                    "sub": [
                        {
                            "id": "new",
                            "caption": "$RAD.widgets.esd.buttonnew",
                            "imageClass": "ri-calendar-event-line"
                        },
                        {
                            "id": "delete",
                            "caption": "$RAD.widgets.esd.buttondelete",
                            "imageClass": "ri-close-line"
                        },
                        {
                            "id": "reload",
                            "caption": "$RAD.widgets.esd.buttonreload",
                            "imageClass": "ri-refresh-line"
                        }]
                }
            ],
            theme: 'light',
            responsive: true,
            handler: true,
            hAlign: 'left',
            dock: 'top',
            autoIconColor: true,
            autoItemColor: false,
            autoFontColor: false
        },

        // Modern feature: Set theme
        setTheme: function (theme) {
            return this.each(function (profile) {
                var root = profile.getSubNode('KEY', true);
                if (root) {
                    root.attr('data-theme', theme);
                    profile.properties.theme = theme;
                }
            });
        },

        // Get current theme
        getTheme: function () {
            var profile = this.get(0);
            if (!profile) return 'light';
            var root = profile.getSubNode('KEY', true);
            return root ? (root.attr('data-theme') || profile.properties.theme || 'light') : (profile.properties.theme || 'light');
        },

        // Toggle between all three themes
        toggleTheme: function () {
            var currentTheme = this.getTheme();
            this.setTheme(currentTheme === 'light' ? 'dark' : (currentTheme === 'dark' ? 'high-contrast' : 'light'));
            return this;
        },

        // Modern initialization trigger

        // Toggle dark mode

        // Responsive layout adjustment

        setARIA: function () {
            return this.each(function (profile) {
                var items = profile.getSubNode('KEY', true),
                    buttons = profile.getSubNode('ITEM', true),
                    groups = profile.getSubNode('GROUP', true);

                items.attr({
                    'role': 'toolbar',
                    'aria-label': ood.getRes('UI.toolbar.label') || '工具栏',
                    'aria-orientation': 'horizontal'
                });

                // 为工具按钮添加ARIA属性
                buttons.each(function (button) {
                    var buttonNode = ood(button);
                    var buttonId = buttonNode.id();
                    if (buttonId) {
                        var subId = buttonId.split('_').pop();
                        var itemData = profile.getItemByDom(button);
                        var label = (itemData ? itemData.caption || itemData.label : subId) || '';

                        buttonNode.attr({
                            'role': 'button',
                            'aria-label': label,
                            'tabindex': '0',
                            'aria-disabled': buttonNode.hasClass('ood-ui-itemdisabled') ? 'true' : 'false'
                        });

                        // 如果是切换按钮，添加状态属性
                        if (itemData && (itemData.type === 'toggle' || itemData.value)) {
                            var isPressed = buttonNode.hasClass('ood-ui-item-checked');
                            buttonNode.attr({
                                'aria-pressed': isPressed ? 'true' : 'false'
                            });
                        }

                        // 如果有下拉菜单，添加相应属性
                        if (itemData && itemData.sub) {
                            buttonNode.attr({
                                'aria-haspopup': 'menu',
                                'aria-expanded': 'false',
                                'aria-controls': buttonId + '_menu'
                            });
                        }
                    }
                });

                // 为工具组添加ARIA属性
                groups.each(function (group) {
                    var groupNode = ood(group);
                    var groupId = groupNode.id();
                    if (groupId) {
                        var subId = groupId.split('_').pop();
                        var groupData = profile.getItemByItemId(subId);

                        groupNode.attr({
                            'role': 'group',
                            'aria-label': groupData ? groupData.caption : '工具栏分组',
                            'aria-orientation': 'horizontal'
                        });
                    }
                });

                // 键盘事件处理需要在应用层面实现
                // OOD框架的事件系统与标准DOM事件API不同
            });
        },
        updateItem: function (subId, options) {
            if (options.type) {
                return arguments.callee.upper.call(this, subId, options);
            } else {
                var self = this,
                    profile = self.get(0),
                    box = profile.box,
                    items = profile.properties.items,
                    rst = profile.queryItems(items, function (o) {
                        return typeof o == 'object' ? o.id === subId : o == subId
                    }, true, true, true),
                    nid, item, n1, n2, n3, n4, n5, t;
                if (ood.isStr(options)) options = {caption: options};

                if (rst.length) {
                    rst = rst[0];
                    if (item = rst[0]) {

                        // [[modify id
                        if (ood.isSet(options.id)) options.id += "";
                        if (options.id && subId !== options.id) {
                            nid = options.id;
                            var m2 = profile.ItemIdMapSubSerialId, v;
                            if (!m2[nid]) {
                                if (v = m2[subId]) {
                                    m2[nid] = v;
                                    delete m2[subId];
                                    profile.SubSerialIdMapItem[v].id = nid;
                                } else {
                                    item.id = nid;
                                }
                            }
                        }
                        delete options.id;
                        // modify id only
                        if (ood.isEmpty(options))
                            return self;
                        //]]

                        //in dom already?
                        n1 = profile.getSubNodeByItemId('ICON', nid || subId);
                        n2 = profile.getSubNodeByItemId('CAPTION', nid || subId);
                        n3 = profile.getSubNodeByItemId('ITEM', nid || subId);
                        n4 = profile.getSubNodeByItemId('LABEL', nid || subId);
                        n5 = profile.getSubNodeByItemId('BTN', nid || subId);

                        if ('value' in options && options.value !== item.value)
                            profile.getSubNodeByItemId('BTN', nid || subId).tagClass('-checked', !!options.value);

                        if ('caption' in options && options.caption !== item.caption) {
                            n2.html(options.caption);
                            if (options.caption && !item.caption)
                                n2.css('display', '');
                            if (!options.caption && item.caption)
                                n2.css('display', 'none');
                        }
                        if ('label' in options && options.label !== item.label) {
                            n4.html(options.label);
                            if (options.label && !item.label)
                                n4.css('display', '');
                            if (!options.label && item.label)
                                n4.css('display', 'none');
                        }
                        if ('disabled' in options && options.disabled !== item.disabled) {
                            if (options.disabled)
                                n3.addClass('ood-ui-itemdisabled');
                            else
                                n3.removeClass('ood-ui-itemdisabled');

                            n5.onMouseout(true, {$force: true})
                        }
                        if ('image' in options && options.image !== item.image)
                            n1.css('background-image', options.image);
                        if ('imagePos' in options && options.imagePos !== item.imagePos)
                            n1.css('background-position', options.imagePos);
                        if ('imageClass' in options && options.imageClass !== item.imageClass) {
                            if (item.imageClass)
                                n1.removeClass(item.imageClass);
                            if (options.imageClass)
                                n1.addClass(options.imageClass);
                        }
                        if ('hidden' in options) {
                            var b = !!options.hidden;
                            if (b) {
                                if (item.hidden !== true) {
                                    n3.css('display', 'none');
                                }
                            } else {
                                if (item.hidden === true) {
                                    n3.css('display', '');
                                }
                            }
                        }

                        //merge options
                        ood.merge(item, options, 'all');
                    }
                }
                return self;
            }
        },
        showItem: function (itemId, value) {
            return this.each(function (profile) {
                var item = profile.getItemByItemId(itemId);
                if (item) {
                    item.hidden = value === false;
                    profile.getSubNodeByItemId('ITEM', itemId).css('display', value === false ? 'none' : '');
                }
            });
        },
        showGroup: function (grpId, value) {
            return this.each(function (profile) {
                ood.arr.each(profile.properties.items, function (o) {
                    if (o.id == grpId) {
                        o.hidden = value === false;
                        return false;
                    }
                });
                var n = profile.getSubNodeByItemId('GROUP', grpId);
                n.css('display', value === false ? 'none' : '');

                ood.resetRun(profile.$xid + ':showgrp', function () {
                    if (profile.renderId && profile.getRootNode().offsetWidth) {
                        ood.UI.$dock(profile, true, true);
                    }
                });
            });
        }

        // setCS 已上移至 UI.js 基类，所有 ood.UI.* 组件统一继承
    },
    Static: {
        _focusNodeKey: 'BTN',
        _ITEMKEY: 'GROUP',
        Templates: {
            tagName: 'div',
            className: 'ood-ui-toolbar {_className}',
            style: '{_style}',
            ITEMS: {
                className: 'ood-uibar ood-uiborder-outset ood-uiborder-radius',
                tagName: 'div',
                style: '{mode}',
                text: '{items}'
            },
            $submap: {
                items: {
                    GROUP: {
                        className: '{groupClass}',
                        // ★ v6.4 四分离-Styles层: 合并 _groupAlignStyle（组级对齐）到style
                        style: '{grpDisplay} {_groupStyle} {_groupAlignStyle}',
                        HANDLER: {
                            className: 'oodfont',
                            $fonticon: 'ood-icon-placeholder',
                            style: '{mode2}'
                        },
                        LIST: {
                            $order: 1,
                            tagName: 'text',
                            text: '{sub}'
                        }
                    }
                },
                'items.sub': {
                    ITEM: {
                        style: '{_itemDisplay}',
                        className: " {disabled}",
                        //for firefox2 image in -moz-inline-box cant change height bug
                        IBWRAP: {
                            tagName: 'div',
                            SPLIT: {
                                style: '{splitDisplay}',
                                className: "ood-uiborder-l ood-uiborder-r",
                                // for auto height
                                text: '&nbsp;'
                            },
                            LABEL: {
                                style: '{labelDisplay}',
                                text: '{label}'
                            },

                            BTN: {
                                tagName: 'button',
                                className: 'ood-uiborder-hidden ood-uiborder-radius ood-showfocus {itemClass}{itemcls}',
                                style: '{itemStyle} {_boxDisplay}{_itemColor}',
                                tabindex: '{_tabindex}',
                                BOXWRAP: {
                                    tagName: 'div',
                                    RULER: {},
                                    ICON: {
                                        $order: 1,
                                        className: 'oodcon {imageClass} {picClass}',
                                        style: '{backgroundImage}{backgroundPosition}{backgroundSize}{backgroundRepeat}{_iconFontSize}{imageDisplay}{iconStyle}{_iconColor}',
                                        text: '{iconFontCode}'
                                    },
                                    CAPTION: {
                                        $order: 1,
                                        text: '{caption}',
                                        style: '{_fontSize}{captionDisplay}{_fontColor}'
                                    },
                                    DROP: {
                                        $order: 3,
                                        className: 'oodfont',
                                        $fonticon: 'ood-uicmd-arrowdrop',
                                        style: '{_dropDisplay}'
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        Appearances: {
            KEY: {
                position: 'absolute',
                overflow: 'hidden',
                left: 0,
                top: 0
            },
            RULER: {
                padding: '0',
                margin: '0',
                width: '0'
            },
            ICON: {
                margin: 0,
                'font-size': '1.25em',
                'color': 'var(--ood-toolbar-icon-color)',
                'transition': 'all 0.2s ease',
                'vertical-align': 'middle'
            },
            'BTN:hover ICON': {
                'color': 'var(--ood-toolbar-item-checked-text)'
            },

            ITEMS: {
                display: 'flex',
                'flex-wrap': 'wrap',
                // 'padding': '0.5em',
                'background-color': 'var(--ood-toolbar-bg)',
                'border': 'var(--ood-toolbar-border)',
                'border-radius': 'var(--ood-radius-sm)',
                'gap': '0.25em',
                'box-shadow': 'var(--ood-shadow)'
            },
            HANDLER: {
                height: '100%',
                width: '.75em',
                background: 'url(' + ood.ini.img_handler + ') repeat-y left top',
                cursor: 'move',
                'vertical-align': 'middle'
            },
            GROUP: {
                // crack for: The IE 'non-disappearing content' bug
                position: 'static',
                padding: '.125em .25em 0 .125em',
                'vertical-align': 'middle',
                // ★ v6.4 四分离-Styles层: 支持组级flex对齐（由_groupAlignStyle内联控制）
                'display': 'flex',
                'align-items': 'center',
                'flex-wrap': 'wrap'
            },
            ITEM: {
                'vertical-align': 'middle',
                padding: '0 .125em',
                margin: '0'
            },
            'SPLIT': {
                $order: 1,
                width: '0',
                'vertical-align': 'middle',
                margin: '0 .25em'
            },
            BTN: {
                'cursor': 'pointer',
                'border-radius': 'var(--ood-radius-sm)',
                'background-color': 'var(--ood-toolbar-bg)',
                'color': 'var(--ood-toolbar-text)',
                'border': '1px solid transparent',
                'transition': 'all 0.2s ease',
                'display': 'inline-flex',
                'align-items': 'center',
                'justify-content': 'center',
                'gap': '0.5em',
                'padding': '0.5em 0.25em',
                //'min-width': '3em',
                'font-weight': 'normal'
            },
            'BTN:hover': {
                'background-color': 'var(--ood-toolbar-item-hover)',
                'box-shadow': 'var(--ood-shadow)'
            },
            'BTN:active': {
                'background-color': 'var(--ood-toolbar-item-active)'
            },
            'BTN-disabled': {
                'opacity': '0.6',
                'cursor': 'not-allowed'
            },
            BOX: {
                height: 'auto'
            },
            'LABEL, CAPTION': {
                'vertical-align': 'middle',
                'margin-left': '.25em',
                'margin-right': '.25em',
                'font-size': '1em'
            },
            LABEL: {
                cursor: 'default',
                'padding': '.25em'
            },
            DROP: {
                'vertical-align': 'middle'
            }
        },
        Behaviors: {
            NoTips: ["GROUP", "HANDLER"],
            HoverEffected: {BTN: ['BTN']},
            ClickEffected: {BTN: ['BTN']},
            DraggableKeys: ["HANDLER"],
            DroppableKeys: ["GROUP", "ITEMS"],
            BTN: {
                onClick: function (profile, e, src) {
                    if (profile.properties.disabled) return false;
                    var id2 = ood.use(src).parent(3).id(),
                        item2 = profile.getItemByDom(id2);
                    if (item2.disabled) return false;

                    var item = profile.getItemByDom(src);
                    if (item.disabled) return false;

                    ood.use(src).focus(true);
                    if (item.type == "statusButton")
                        ood.use(src).tagClass('-checked', item.value = !item.value);

                    profile.boxing().onClick(profile, item, item2, e, src, item.id);
                    return false;
                }
            }
        },
        DataModel: {
            theme: {
                ini: 'light',
                listbox: ['light', 'dark', 'high-contrast'],
                action: function (v) {
                    this.boxing().setTheme(v);
                }
            },

            expression: {
                ini: '',
                action: function () {
                }
            },
            listKey: null,
            iconColors: null,
            itemColors: null,
            fontColors: null,
            autoFontColor: {
                ini: false,
                action: function () {
                    this.boxing().refresh();
                }
            },
            autoIconColor: {
                ini: true,
                action: function () {
                    this.boxing().refresh();
                }
            },
            autoItemColor: {
                ini: false,
                action: function () {
                    this.boxing().refresh();
                }
            },

            height: {
                ini: 'auto',
                readonly: true
            },
            iconFontSize: {
                ini: '',
                action: function (v) {
                    this.getSubNode('ICON', true).css('font-size', v);
                }
            },
            width: {
                $spaceunit: 1,
                ini: 'auto'
            },

            left: {
                $spaceunit: 1,
                ini: 0
            },
            top: {
                $spaceunit: 1,
                ini: 0
            },

            handler: {
                ini: true,
                action: function (v) {
                    this.getSubNode('HANDLER', true).css('display', v ? '' : 'none');
                }
            },
            position: 'absolute',
            hAlign: {
                ini: 'left',
                listbox: ['left', 'center', 'right'],
                action: function (v) {
                    this.getSubNode('ITEMS', true).css('textAlign', v);
                }
            },
            // ★ v6.4 四分离-Properties层: 组级对齐（per-group align）
            // 声明式: items定义中 { id:'mode', groupAlign:'right', sub:[...] }
            // 编程式: setGroupAlign(groupId, align) / getGroupAlign(groupId)
            // 行为: left=默认, right=margin-left:auto, center=flex:1+justify-content:center
            groupAlignEnabled: {
                ini: true,
                hidden: true,
                caption: 'Group Align Enabled'
            },
            dock: {
                ini: 'top',
                listbox: ['top', 'bottom', 'left', 'right']
            }
            // 移除了 items 属性定义，因为现在在 Instance 部分的 iniProp 对象中定义了默认值
        },
        EventHandlers: {
            onClick: function (profile, item, group, e, src, itemid) {
            }
        },
        _adjustItems: function (arr) {
            if (!arr) arr = [ood.stamp() + ''];
            if (ood.isStr(arr)) arr = [arr];

            var a = ood.copy(arr), m;
            ood.arr.each(a, function (o, i) {
                if (ood.isArr(o)) {
                    o = {
                        id: ood.id(),
                        sub: o
                    };
                }
                if (ood.isHash(o)) {
                    //copy group
                    a[i] = ood.copy(o);
                    a[i].sub = [];
                    //copy sub(tool item)
                    if (o.sub)
                        ood.arr.each(o.sub, function (v) {
                            a[i].sub.push(ood.isHash(v) ? ood.copy(v) : {id: v + ""});
                        });
                }
            });
            return a;
        },


        _onDrop: function (profile, e, src, key, data, item) {
            var k = profile.getKey(ood.use(src).id()),
                po = data.profile,
                ps = data.domId,
                oitem,
                t = ood.absObj.$specialChars;

            //remove
            oitem = ood.clone(po.getItemByDom(ps), function (o, i) {
                return !t[(i + '').charAt(0)]
            });
            po.boxing().removeItems([oitem.id], 'GROUP', true);

            if (k == profile.keys.GROUP)
                profile.boxing().insertItems([oitem], item.id, true);
            else
                profile.boxing().insertItems([oitem]);

            data._new = oitem;
            return false;
        },
        _prepareData: function (profile) {
            var d = arguments.callee.upper.call(this, profile);
            var p = profile.properties, ns = this;
            d.mode = p.hAlign != 'left' ? ('text-align:' + p.hAlign + ';') : '';
            ood.arr.each(d.items, function (item) {
                if (item.sub) {
                    ood.arr.each(item.sub, function (subitem) {
                        var index = subitem.index;
                        if (!index) {
                            index = ood.arr.indexOf(item.sub, subitem);
                        }
                        profile.boxing()._autoColor(subitem, index, p);
                    })
                }

            })
            return d;
        },

        _prepareItem: function (profile, oitem, sitem, pid, index, len, mapCache, serialId) {
            var ns = this, p = profile.properties,
                dn = 'display:none',

                tabindex = profile.properties.tabindex,
                fun = function (profile, dataItem, item, pid, index, len, mapCache, serialId) {
                    var id = dataItem[ood.UI.$tag_subId] = typeof serialId == 'string' ? serialId : ('a_' + profile.pickSubId('aitem')),
                        t;
                    if (typeof item == 'string')
                        item = {caption: item};

                    if (false !== mapCache) {
                        profile.ItemIdMapSubSerialId[item.id] = id;
                        profile.SubSerialIdMapItem[id] = item;
                    }

                    if (item['object']) {
                        dataItem['object'] = ns._prepareInlineObj(profile, item, tabindex);
                    } else {

                        ood.arr.each(ood.toArr('itemWidth,bgimg,position,itemHeight,imgWidth,imgHeight,itemPadding,itemMargin,iconFontSize,fontSize,autoItemSize,autoImgSize'), function (i) {
                            item[i] = ood.isSet(item[i]) ? item[i] : p[i];
                        });


                        // for compitable with older versions
                        if (item.statusButton) {
                            item.type = "statusButton";
                            delete item.statusButton;
                        }
                        else if (item.dropButton) {
                            item.type = "dropButton";
                            delete item.dropButton;
                        }
                        else if (item.split) {
                            item.type = "split";
                            delete item.split;
                        }

                        if (item.type !== "split" && !item.caption) {
                            item.caption = "";
                        }

                        ood.UI.adjustData(profile, item, dataItem);

                        if (item.type == "statusButton" && !!item.value)
                            dataItem.itemcls = " ood-uiborder-hidden-checked " + profile.getClass('BTN', '-checked', !!item.value);


                        dataItem._tabindex = tabindex;
                        dataItem.splitDisplay = dataItem.type == "split" ? '' : dn;
                        dataItem.labelDisplay = dataItem.label ? '' : dn;
                        dataItem._iconFontSize = dataItem.iconFontSize;
                        dataItem._fontSize = dataItem.fontSize;
                        dataItem._boxStyle = dataItem.boxStyle;
                        dataItem.captionDisplay = dataItem.caption ? '' : dn;
                        dataItem._dropDisplay = item.type == "dropButton" ? '' : dn;
                        dataItem._boxDisplay = (dataItem.type !== "split" && (dataItem.caption || dataItem.image || dataItem.imageClass)) ? '' : dn;
                    }
                    dataItem._itemDisplay = item.hidden ? dn : '';
                    item._pid = pid;
                };

            if (oitem.sub) {
                ood.arr.each(oitem.sub, function (subitem) {
                    var subindex = subitem.index;
                    if (!subindex) {
                        subindex = ood.arr.indexOf(oitem.sub, subitem);
                    }
                    profile.boxing()._autoColor(subitem, subindex, p);
                })
            }

            if (pid) {
                fun(profile, oitem, sitem, pid, index, len, mapCache, serialId);
            } else {
                var arr = [],
                    dataItem,
                    a = sitem.sub || [];

                pid = sitem.id;
                oitem.mode2 = ('handler' in sitem) ? (sitem.handler ? '' : dn) : (profile.properties.handler ? '' : dn);
                oitem.grpDisplay = sitem.hidden ? dn : '';
                oitem._groupStyle = sitem.groupStyle ? sitem.groupStyle : "";
                // ★ v6.4 四分离-Styles层: 组级扩展属性harvest
                //   groupAlign:   'left'|'center'|'right' → 生成_groupAlignStyle
                //   groupStyleExt: 额外CSS字符串 → 追加到_groupStyle
                //   groupClass:   额外CSS类名 → 追加到groupClass
                var gAlign = sitem.groupAlign;
                if (gAlign === 'right') {
                    oitem._groupAlignStyle = 'margin-left:auto;flex:0 0 auto;';
                } else if (gAlign === 'center') {
                    oitem._groupAlignStyle = 'flex:1 1 auto;justify-content:center;';
                } else {
                    oitem._groupAlignStyle = ''; // left/default
                }
                // 合并 groupStyleExt 到 _groupStyle
                if (sitem.groupStyleExt) {
                    oitem._groupStyle = (oitem._groupStyle ? oitem._groupStyle + ';' : '') + sitem.groupStyleExt;
                }
                // 合并 groupClass 到 groupClass（声明式groupClass追加到模板groupClass）
                if (sitem.groupClass) {
                    var gcStr = ood.isArr(sitem.groupClass) ? sitem.groupClass.join(' ') : ('' + sitem.groupClass);
                    oitem.groupClass = (oitem.groupClass ? oitem.groupClass + ' ' : '') + gcStr;
                }
                oitem.sub = arr;

                ood.arr.each(a, function (item) {
                    dataItem = {id: item.id, groupStyle: oitem.groupStyle};
                    fun(profile, dataItem, item, pid, index, len, mapCache, serialId);
                    arr.push(dataItem);
                });
            }
        },

        // ══════════════════════════════════════════════════════════
        // ★ v6.4 四分离-Behaviors层: 组级对齐/样式/类 编程式API
        // ══════════════════════════════════════════════════════════
        /**
         * 设置组级对齐
         * @param {string} groupId 组ID
         * @param {string} align 'left'|'center'|'right'
         */
        setGroupAlign: function (groupId, align) {
            return this.each(function (profile) {
                if (['left', 'center', 'right'].indexOf(align) < 0) return;
                var gNode = profile.getSubNodeByItemId('GROUP', groupId);
                if (!gNode || !gNode.get) return;
                var el = gNode.get(0);
                if (!el) return;
                if (align === 'right') {
                    el.style.marginLeft = 'auto';
                    el.style.flex = '0 0 auto';
                } else if (align === 'center') {
                    el.style.flex = '1 1 auto';
                    el.style.justifyContent = 'center';
                    el.style.marginLeft = '';
                } else {
                    el.style.marginLeft = '';
                    el.style.flex = '';
                    el.style.justifyContent = '';
                }
                // 同步到数据模型
                ood.arr.each(profile.properties.items, function (g) {
                    if (g && g.id === groupId) g.groupAlign = align;
                });
            });
        },

        /**
         * 获取组级对齐
         */
        getGroupAlign: function (groupId) {
            var result = 'left';
            this.each(function (profile) {
                ood.arr.each(profile.properties.items || [], function (g) {
                    if (g && g.id === groupId) result = g.groupAlign || 'left';
                });
            });
            return result;
        },

        /**
         * 设置组级样式（CSS对象或字符串）
         */
        setGroupStyle: function (groupId, styles) {
            return this.each(function (profile) {
                var gNode = profile.getSubNodeByItemId('GROUP', groupId);
                if (!gNode || !gNode.get) return;
                var el = gNode.get(0);
                if (!el) return;
                if (typeof styles === 'string') {
                    styles.split(';').forEach(function (pair) {
                        var idx = pair.indexOf(':');
                        if (idx > 0) {
                            var k = pair.substring(0, idx).trim();
                            var v = pair.substring(idx + 1).trim();
                            if (k) el.style[k.replace(/-([a-z])/g, function (m, c) { return c.toUpperCase(); })] = v;
                        }
                    });
                } else if (styles && typeof styles === 'object') {
                    Object.keys(styles).forEach(function (k) { el.style[k] = styles[k]; });
                }
            });
        },

        /**
         * 设置组级CSS类
         */
        setGroupClass: function (groupId, classes) {
            return this.each(function (profile) {
                var gNode = profile.getSubNodeByItemId('GROUP', groupId);
                if (!gNode || !gNode.get) return;
                var el = gNode.get(0);
                if (!el) return;
                var arr = ood.isArr(classes) ? classes : [classes];
                arr.forEach(function (c) { if (c) el.classList.add(c); });
            });
        },

        /**
         * 批量应用所有声明式组级扩展（render后调用）
         */
        applyAllGroupExtensions: function () {
            return this.each(function (profile) {
                // 声明式扩展已在_prepareItem中处理，此处无需额外操作
                // 保留此方法用于编程式批量应用场景的扩展点
            });
        },



    }
});