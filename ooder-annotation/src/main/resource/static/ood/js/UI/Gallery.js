ood.Class("ood.UI.Gallery", "ood.UI.List", {
    Instance: {
        iniProp: {
            items: [
                {id: 'item1', caption: '图片1', imageClass: 'ri ri-image-line', desc: '这是第一张图片'},
                {id: 'item2', caption: '图片2', imageClass: 'ri ri-image-2-line', desc: '这是第二张图片'},
                {id: 'item3', caption: '图片3', imageClass: 'ri ri-image-add-line', desc: '这是第三张图片'},
                {id: 'item4', caption: '图片4', imageClass: 'ri ri-gallery-line', desc: '这是第四张图片'}
            ],
            value: 'item1',
            width: '32em',
            height: '20em'
        },

        getStatus: function (id) {
            var item = this.get(0).getItemByItemId(id);
            return (item && item._status) || 'ini';
        },

        _afterInsertItems: function (profile) {
            profile.getSubNodes("IMAGE", true).each(function (o) {
                if (o.src == ood.ini.img_bg) {
                    o.src = o.title;
                    o.title = '';
                }
            });
        },

        updateItemData: function (profile, item) {
            this.get(0).box._prepareItem(this.get(0), item);
            this.get(0).boxing().refresh();
        }
    },
    Initialize: function () {
        var t = this.getTemplate();
        t.$submap = {
            items: {
                ITEM: {
                    tabindex: '{_tabindex}',
                    className: 'ood-uitembg ood-uiborder-radius ood-showfocus {itemClass} {disabled} {readonly}',
                    style: 'padding:{itemPadding};margin:{itemMargin};{_itemSize};{itemStyle}{_itemColor}',
                    ITEMFRAME: {
                        style: '{_inneritemSize};{_bgimg}; {_itemposition}',
                        COMMENT: {
                            tagName: 'div',
                            className: 'ood-ui-ellipsis',
                            text: '{comment}',
                            style: '{commentDisplay};{_fontColor}',
                            $order: 2
                        },
                        CONTENT: {
                            tagName: 'div',
                            $order: 1,
                            className: '{contentClass}',
                            style: '{_loadbg}',
                            ICON: {
                                className: 'oodfont {_imageClass}',
                                style: '{_fontSize};{_iconColor};{_icon};{_position}',
                                text: '{iconFontCode}'
                            },
                            IMAGE: {
                                tagName: 'img',
                                src: ood.ini.img_bg,
                                title: '{image}',
                                style: '{_innerimgSize};{imgStyle}'
                            }
                        },
                        CAPTION: {
                            tagName: 'div',
                            className: 'ood-ui-ellipsis',
                            style: '{capDisplay}',
                            text: '{caption}',
                            $order: 0
                        }
                    },
                    FLAG: {
                        $order: 20,
                        className: 'ood-display-none {flagClass}',
                        style: '{_flagStyle};{flagStyle}',
                        text: '{flagText}'
                    },
                    EXTRA: {
                        text: '{ext}',
                        $order: 30
                    }
                }
            }
        };
        this.setTemplate(t);

        ood.UI.IconList = ood.UI.Gallery;
        ood.UI.InfoBlock = ood.UI.Gallery;
        var key = "ood.UI.IconList";
        ood.absBox.$type[key.replace("ood.UI.", "")] = ood.absBox.$type[key] = key;
        var key2 = "ood.UI.InfoBlock";
        ood.absBox.$type[key2.replace("ood.UI.", "")] = ood.absBox.$type[key2] = key2;
    },
    Static: {
        IMGNODE: 1,
        Appearances: {
            EXTRA: {
                display: 'none'
            },
            KEY: {
                overflow: 'visible'
            },
            ITEMS: {
                position: 'relative',
                overflow: 'auto',
                'overflow-x': 'hidden'
            },
            'ITEMS-nowrap': {
                'white-space': 'nowrap'
            },
            ITEM: {
                display: 'inline-block',
                position: 'relative',
                cursor: 'pointer',
                'vertical-align': 'top',
                margin: 'var(--ood-spacing-xs)',
                'background-color': 'var(--ood-bg-card)',
                'border-radius': 'var(--ood-radius-md)',
                'box-shadow': 'var(--ood-shadow-sm)',
                transition: 'all 0.2s ease'
            },
            'ITEM:hover': {
                'box-shadow': 'var(--ood-shadow-md)',
                'transform': 'translateY(-2px)'
            },
            'ITEM-selected': {
                'box-shadow': '0 0 0 2px var(--ood-primary)',
                'background-color': 'var(--ood-bg-active)'
            },
            'ITEM-active': {
                'transform': 'scale(0.97)',
                'box-shadow': 'var(--ood-shadow-sm)'
            },
            'ITEM-focus': {
                'outline': '2px solid var(--ood-primary)',
                'outline-offset': '2px'
            },
            ITEMFRAME: {
                display: 'block',
                position: 'relative',
                overflow: 'hidden',
                border: 0,
                padding: 0,
                margin: 0,
                'flex': '1'
            },
            IBWRAP: {},
            IMAGE: {
                display: 'inline-block',
                visibility: 'hidden',
                'vertical-align': 'middle'
            },
            CAPTION: {
                'text-align': 'center',
                overflow: 'hidden',
                'white-space': 'nowrap',
                'font-weight': 'bold',
                "font-size": "var(--ood-font-size-lg)",
                "margin-top": "var(--ood-spacing-sm)",
                "padding": "0 var(--ood-spacing-xs)",
                "height": "auto",
                "color": "var(--ood-text-primary)"
            },
            CONTENT: {
                'text-align': 'center',
                'white-space': 'nowrap',
                'background-repeat': 'no-repeat',
                'font-size': 'var(--ood-font-size-base)',
                'color': 'var(--ood-text-secondary)',
                'min-height': '2em',
                'padding': 'var(--ood-spacing-xs)'
            },
            COMMENT: {
                display: 'block',
                margin: 'var(--ood-spacing-xs)',
                'text-align': 'center',
                'font-size': 'var(--ood-font-size-sm)',
                'color': 'var(--ood-text-muted)'
            },
            FLAG: {
                'width': "2em",
                "height": "2em",
                'right': "var(--ood-spacing-sm)",
                'top': "var(--ood-spacing-sm)",
                'font-size': "var(--ood-font-size-sm)",
                'color': "var(--ood-warning)",
                'position': 'absolute',
                'z-index': 10
            }
        },
        Behaviors: {
            IMAGE: {
                onLoad: function (profile, e, src) {
                    var img = ood.use(src).get(0), path = img.src;
                    if (path != ood.ini.img_bg) {
                        var p = profile.properties,
                            nn = ood.use(src),
                            node = nn.get(0),
                            item = profile.getItemByDom(src);
                        if (!item) return;
                        var icon = profile.getSubNodeByItemId('ICON', item.id);
                        if (item.autoImgSize || p.autoImgSize) {
                            nn.attr('width', '');
                            nn.attr('height', '');
                        } else {
                            nn.attr('width', item.imgWidth);
                            nn.attr('height', item.imgWidth);
                        }

                        icon.removeClass('ood-icon-loading');
                        if (!item.iconFontCode && !item.imageClass && !item.icon) {
                            icon.addClass("ood-display-none");
                        }
                        nn.onLoad(null).onError(null).$removeEventHandler('load').$removeEventHandler('error');

                        item._status = 'loaded';
                        if (ood.ini.img_blank == path) {
                            node.style.visibility = "hidden";
                            node.style.display = "none";
                        } else {
                            node.style.visibility = "visible";
                            node.style.display = "";
                        }
                    }
                },
                onError: function (profile, e, src) {
                    var item = profile.getItemByDom(src);
                    if (item._status == 'error') return;

                    var p = profile.properties,
                        nn = ood.use(src),
                        node = nn.get(0),
                        icon = profile.getSubNodeByItemId('ICON', item.id);

                    icon.removeClass('ood-icon-loading ood-display-none').addClass('ood-load-error');
                    nn.onLoad(null).onError(null).$removeEventHandler('load').$removeEventHandler('error');
                    node.style.visibility = "hidden";
                    node.style.display = "none";
                    item._status = 'error';
                }
            },
            FLAG: {
                onClick: function (profile, e, src) {
                    var item = profile.getItemByDom(src),
                        box = profile.boxing();

                    if (profile.onFlagClick) {
                        box.onFlagClick(profile, item, e, src);
                        return false;
                    }
                }
            }
        },
        DataModel: {
            tagCmds: {
                ini: null,
                caption: ood.getResText("DataModel.tagCommands") || "标签命令"
            },
            expression: {
                ini: '',
                caption: ood.getResText("DataModel.expression") || "表达式",
                action: function () {
                }
            },
            bgimg: {
                ini: null,
                caption: ood.getResText("DataModel.backgroundImage") || "背景图片"
            },
            iotStatus: {
                ini: null,
                caption: ood.getResText("DataModel.iotStatus") || "物联网状态"
            },
            tagCmdsAlign: {
                ini: null,
                caption: ood.getResText("DataModel.tagCommandsAlign") || "标签命令对齐方式"
            },
            flagText: {
                ini: null,
                caption: ood.getResText("DataModel.flagText") || "标记文本"
            },
            flagClass: {
                ini: null,
                caption: ood.getResText("DataModel.flagClass") || "标记样式类"
            },
            flagStyle: {
                ini: null,
                caption: ood.getResText("DataModel.markStyle") || "标记样式"
            },
            iconColors: {
                ini: null,
                caption: ood.getResText("DataModel.iconColors") || "图标颜色列表"
            },
            itemColors: {
                ini: null,
                caption: ood.getResText("DataModel.itemColors") || "项目颜色列表"
            },
            fontColors: {
                ini: null,
                caption: ood.getResText("DataModel.fontColors") || "字体颜色列表"
            },
            autoFontColor: {
                ini: false,
                caption: ood.getResText("DataModel.autoFontColor") || "自动填充颜色",
                action: function () {
                    this.boxing().refresh();
                }
            },
            autoIconColor: {
                ini: true,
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
            autoImgSize: {
                ini: false,
                caption: ood.getResText("DataModel.autoImgSize") || "自动图片大小",
                action: function () {
                    this.boxing().refresh();
                }
            },
            autoItemSize: {
                ini: true,
                caption: ood.getResText("DataModel.autoItemSize") || "自动项目大小",
                action: function () {
                    this.boxing().refresh();
                }
            },
            iconOnly: {
                ini: false,
                caption: ood.getResText("DataModel.iconOnly") || "仅显示图标",
                action: function () {
                    this.boxing().refresh();
                }
            },
            iconFontSize: {
                ini: '',
                caption: ood.getResText("DataModel.iconFontSize") || "图标字体大小",
                action: function (v) {
                    this.getSubNode('ICON', true).css('font-size', v);
                }
            },
            backgroundColor: {
                ini: '',
                type: "color",
                caption: ood.getResText("DataModel.bgColor") || "背景颜色",
                action: function (value) {
                    this.getSubNode('ITEMS', true).css('background-color', value);
                }
            },
            itemMargin: {
                ini: 6,
                caption: ood.getResText("DataModel.itemSpacing") || "项目间距",
                action: function (v) {
                    this.getSubNode('ITEM', true).css('margin', v || 0);
                }
            },
            itemPadding: {
                ini: 2,
                caption: ood.getResText("DataModel.itemPadding") || "项目内边距",
                action: function (v) {
                    this.getSubNode('ITEM', true).css('padding', v || 0);
                }
            },
            itemWidth: {
                $spaceunit: 1,
                ini: 32,
                caption: ood.getResText("DataModel.itemWidth") || "项目宽度",
                action: function (v) {
                    this.getSubNode('ITEMFRAME', true).width(v || '');
                }
            },
            itemHeight: {
                $spaceunit: 1,
                ini: 32,
                caption: ood.getResText("DataModel.itemHeight") || "项目高度",
                action: function (v) {
                    this.getSubNode('ITEMFRAME', true).height(v || '');
                }
            },
            imgWidth: {
                ini: 16,
                caption: ood.getResText("DataModel.imgWidth") || "图片宽度",
                action: function (v) {
                    this.getSubNode('IMAGE', true).width(v || '');
                }
            },
            imgHeight: {
                ini: 16,
                caption: ood.getResText("DataModel.imgHeight") || "图片高度",
                action: function (v) {
                    this.getSubNode('IMAGE', true).height(v || '');
                }
            },
            width: {
                $spaceunit: 1,
                caption: ood.getResText("DataModel.width") || "宽度"
            },
            height: {
                $spaceunit: 1,
                caption: ood.getResText("DataModel.height") || "高度"
            },
            columns: {
                ini: 0,
                caption: ood.getResText("DataModel.columns") || "列数",
                action: function () {
                    this.boxing().refresh();
                }
            },
            rows: {
                ini: 0,
                caption: ood.getResText("DataModel.rows") || "行数",
                action: function () {
                    this.boxing().refresh();
                }
            }
        },
        EventHandlers: {
            onCmd: null,
            onFlagClick: function (profile, item, e, src) {
            }
        },
        _prepareData: function (profile) {
            var d = arguments.callee.upper.call(this, profile), p = profile.properties, ns = this;
            if (p.cols) d._itemscls1 = profile.getClass('ITEMS', '-nowrap');

            ood.arr.each(d.items, function (item) {
                var index = item.index;
                if (!index) {
                    index = ood.arr.indexOf(d.items, item);
                }
                profile.boxing()._autoColor(item, index, p);
            });

            return d;
        },

        _prepareItem: function (profile, item, oitem, pid, index, len) {
            var p = profile.properties,
                cols = p.columns,
                rows = p.rows,
                auto1 = item.autoItemSize || p.autoItemSize,
                auto2 = item.autoImgSize || p.autoImgSize,
                t;

            profile.boxing()._autoColor(item, index, p);

            ood.arr.each(ood.toArr('itemWidth,backgroundColor,bgimg,iconColor,fontColor,itemColor,iotStatus,position,itemHeight,imgWidth,imgHeight,itemPadding,itemMargin,iconFontSize,autoItemSize,autoImgSize'), function (i) {
                item[i] = ood.isSet(item[i]) ? item[i] : p[i];
            });

            if (p.flagClass && !item.flagClass) {
                item.flagClass = p.flagClass;
            }
            if (p.flagStyle && !item.flagStyle) {
                item.flagStyle = p.flagStyle;
            }
            if (p.flagText && !item.flagText) {
                item.flagText = p.flagText;
            }

            item.itemWidth = (!auto1 && (t = item.itemWidth)) ? profile.$forceu(t) : '';
            item.itemHeight = (!auto1 && (t = item.itemHeight)) ? profile.$forceu(t) : '';
            item.itemMargin = (t = item.itemMargin) ? profile.$forceu(t) : 0;
            item.itemPadding = (t = item.itemPadding) ? profile.$forceu(t) : 0;
            item.imgWidth = (!auto2 && (t = item.imgWidth)) ? profile.$forceu(t) : '';
            item.imgHeight = (!auto2 && (t = item.imgHeight)) ? profile.$forceu(t) : '';
            item._tabindex = p.tabindex;

            if (item.fontColor) item._fontColor = "color:" + item.fontColor;
            if (item.iconColor) item._iconColor = "color:" + item.iconColor;
            if (item.itemColor) item._iconColor = "color:" + item.itemColor;
            if (item.icon) item._icon = "background-image: url(" + item.icon + ")";
            if (item.position) item._position = "background-position:" + item.position;
            if (item.bgimg) item._bgimg = "background-image: url(/" + item.bgimg + ")";
            if (t = item.iconFontSize) item._fontSize = "font-size:" + t;

            item._imageClass = '';
            if (!item.iconFontCode && !item.imageClass) item._imageClass += 'ood-icon-loading';
            if (item.imageClass) {
                item._imageClass += ' ' + item.imageClass;
            } else {
                item._imageClass = ' icon1';
            }

            if (item.flagText || item.flagClass) item._flagStyle = 'display:block';
            if (!item.flagClass) item.flagClass = 'ood-uiflag-1';

            if (p.iconOnly) {
                delete item.caption;
                delete item.comment;
            }

            if ((item.caption = item.caption || '') === '') item.capDisplay = 'display:none;';
            if ((item.comment = item.comment || '') === '') item.commentDisplay = 'display:none;';
            item._itemSize = '';
            if (cols)
                item._itemSize += 'width:' + (100 / cols + '%') + ';border:0;margin-left:0;margin-right:0;padding-left:0;padding-right:0;';
            if (rows)
                item._itemSize += 'height:' + (100 / rows + '%') + ';border:0;margin-top:0;margin-bottom:0;padding-top:0;padding-bottom:0;';

            if (!auto1) item._inneritemSize = (!cols && item.itemWidth ? ('width:' + item.itemWidth + ';') : '') +
                (!rows && item.itemHeight ? ('height:' + item.itemHeight) : '');
            if (!auto2)
                item._innerimgSize = (item.imgWidth ? ('width:' + item.imgWidth + ';') : '') + (!rows && item.imgHeight ? ('height:' + item.imgHeight) : '');
        },

    }
});
