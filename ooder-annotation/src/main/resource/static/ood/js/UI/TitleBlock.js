ood.Class("ood.UI.TitleBlock", "ood.UI.Gallery", {
    Instance: {
        iniProp: {
            "items": [
                {
                    "id": "item1",
                    "title": "信息报送",
                    "more": "&gt;&gt; 更多",
                    "msgnum": "1",
                    "flagClass": "ri-grid-line",
                    "caption": "item1"
                },
                {
                    "id": "item2",
                    "title": "日常审批",
                    "more": "&gt;&gt; 更多",
                    "msgnum": "21",
                    "flagClass": "bpmfont bpmVueFlyActivityOperation",
                    "caption": "item2"
                },
                {
                    "id": "item3",
                    "title": "会议通知",
                    "more": "&gt;&gt; 更多",
                    "msgnum": "7",
                    "flagClass": "bpmfont bpmhuiyitongzhi2",
                    "caption": "item3"
                },
                {
                    "id": "item4",
                    "title": "请销假",
                    "more": "&gt;&gt; 更多",
                    "msgnum": "0",
                    "flagClass": "ri ri-time-line",
                    "caption": "item4"
                }
            ],
            "dock": "fill",
            "selMode": "none",
            "borderType": "none",
            "columns": 2
        }
    },
    Initialize: function () {
        var t = this.getTemplate();
        t.$submap = {
            items: {
                ITEM: {
                    tabindex: '{_tabindex}',
                    className: 'ood-uitembg ood-uiborder-radius ood-showfocus {itemClass} {disabled} {readonly}',
                    style: 'padding:{itemPadding};margin:{itemMargin};{_itemSize}{itemStyle};{_itemColor}',
                    ITEMFRAME: {
                        style: '{_inneritemSize};{_bgColor}; {_position}',
                        MSGNUM: {
                            tagName: 'div',
                            className: 'ood-ui-ellipsis',
                            style: '{capDisplay}; {_fontColor}',
                            text: '{msgnum}',
                            $order: 0
                        },
                        TITLE: {
                            tagName: 'div',
                            className: 'ood-ui-ellipsis',
                            style: '{capDisplay};{_fontColor}',
                            text: '{_title}',
                            $order: 3,
                            IMAGE: {
                                tagName: 'img',
                                src: ood.ini.img_bg,
                                title: '{image}',
                                style: '{_innerimgSize};{imgStyle};{_iconColor}'
                            }
                        },
                        MORE: {
                            tagName: 'div',
                            className: 'ood-ui-ellipsis',
                            style: '{capDisplay};{_moreBgColor};',
                            text: '{more}',
                            $order: 4
                        }
                    },
                    FLAG: {
                        $order: 20,
                        className: 'ood-display-none {flagClass}',
                        style: '{_flagStyle};{flagStyle};font-size:{iconFontSize};{_fontColor}',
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
    },
    Static: {
        Appearances: {
            ITEM: {
                display: 'inline-block',
                
                position: 'relative',
                cursor: 'pointer',
                'vertical-align': 'top',
                margin: 0
            },
            MSGNUM: {
                'text-align': 'right',
                overflow: 'hidden',
                "color": "var(--ood-title-text)",
                'white-space': 'nowrap',
                'font-weight': 'bold',
                "font-size": '2em',
                "margin-top": "var(--ood-spacing-xs)",
                "margin-right": "var(--ood-spacing-sm)",
                "height": "35px"
            },
            TITLE: {
                "color": "var(--ood-title-text)",
                display: 'block',
                'margin-right': 'var(--ood-spacing-xs)',
                'text-align': 'right',
                'font-size': '1em'
            },
            MORE: {
                "color": "var(--ood-title-text)",
                display: 'block',
                "background-color": "var(--ood-title-more-bg)",
                'margin-top': 'var(--ood-spacing-sm)',
                "text-align": "center",
                'font-size': '0.75em'
            },
            FLAG: {
                'left': "var(--ood-spacing-sm)",
                'top': "0.2em",
                'text-align': "left",
                'color': "var(--ood-title-text)",
                "opacity": 0.2,
                'position': 'absolute',
                'z-index': 10
            }
        },
        Behaviors: {
            TITLE: {
                onClick: function (profile, e, src) {
                    var item = profile.getItemByDom(src),
                        box = profile.boxing();

                    if (profile.onTitleClick) {
                        box.onTitleClick(profile, item, e, src);
                        return false;
                    }
                }
            },
            MORE: {
                onClick: function (profile, e, src) {
                    var item = profile.getItemByDom(src),
                        box = profile.boxing();

                    if (profile.onMoreClick) {
                        box.onMoreClick(profile, item, e, src);
                        return false;
                    }
                }
            }
        },
        DataModel: {
            moreColors: {
                ini: null,
                caption: ood.getResText("DataModel.moreColors") || "更多颜色"
            },
            autoIconColor: {
                ini: false,
                caption: ood.getResText("DataModel.autoIconColor") || "自动图标颜色",
                action: function () {
                    this.boxing().refresh();
                }
            },
            autoItemColor: {
                ini: true,
                caption: ood.getResText("DataModel.autoItemColor") || "自动项目颜色",
                action: function () {
                    this.boxing().refresh();
                }
            },
            autoFontColor: {
                ini: false,
                caption: ood.getResText("DataModel.autoFontColor") || "自动字体颜色",
                action: function () {
                    this.boxing().refresh();
                }
            },
            iconFontSize: {
                ini: '3.5em',
                caption: ood.getResText("DataModel.iconFontSize") || "图标字体大小",
                action: function (v) {
                    this.getSubNode('FLAG', true).css('font-size', v);
                }
            },
            itemMargin: {
                ini: 0,
                caption: ood.getResText("DataModel.itemSpacing") || "项目间距",
                action: function (v) {
                    this.getSubNode('ITEM', true).css('margin', v || 0);
                }
            },
            itemPadding: {
                ini: 0,
                caption: ood.getResText("DataModel.itemPadding") || "项目内边距",
                action: function (v) {
                    this.getSubNode('ITEM', true).css('padding', v || 0);
                }
            }
        },
        EventHandlers: {
            onMoreClick: function (profile, item, e, src) {
            },
            onTitleClick: function (profile, item, e, src) {
            }
        },
        _prepareItem: function (profile, item, oitem, pid, index, len) {
            arguments.callee.upper.call(this, profile, item, oitem, pid, index, len);

            if (item.title) {
                item._title = item.title;
            } else if (item.caption) {
                item._title = item.caption;
            }
        }
    }
});
