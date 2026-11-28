ood.Class("ood.UI.ContentBlock", "ood.UI.TitleBlock", {
    Instance: {
        iniProp: {
            "items": [
                {
                    "id": "item1",
                    "title": "上报信息",
                    "datetime": "2024-9-9 12:00",
                    "flagClass": "ri-arrow-left-right-line",
                    "flagText": "管理员",
                    "caption": "item1"
                },
                {
                    "id": "item2",
                    "title": "信息报送",
                    "datetime": "2024-9-9 12:00",
                    "flagClass": "ri ri-drag-move-line",
                    "flagText": "管理员",
                    "caption": "item2"
                }
            ],
            "dock": "fill",
            "selMode": "none",
            "borderType": "none",
            "columns": 1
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
                        style: '{_inneritemSize};{_bgColor}; {_position}',
                        DATETIME: {
                            tagName: 'div',
                            className: 'ood-ui-ellipsis',
                            style: '{capDisplay} ;{_fontColor}',
                            text: '{datetime}',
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
            ITEMS: {
                position: 'relative',
                overflow: 'auto',
                'overflow-x': 'hidden',
                padding: "32px 0px 20px 0px",
                zoom: ood.browser.ie6 ? 1 : null
            },
            ITEM: {
                display: 'inline-block',
                
                position: 'relative',
                cursor: 'pointer',
                'vertical-align': 'top',
                margin: 0
            },
            ITEMFRAME: {
                display: 'block',
                
                position: 'relative',
                overflow: 'hidden',
                border: 0,
                padding: "10px 32px 10px 32px",
                margin: 0,
                '-moz-box-flex': '1'
            },
            DATETIME: {
                'text-align': 'left',
                overflow: 'hidden',
                "color": "var(--ood-text-secondary)",
                'white-space': 'nowrap',
                'font-weight': 'Regular',
                "font-size": '26px',
                "left": "0.5em",
                "line-height": "36px",
                "margin-top": "5px",
                "margin-right": "0.5em",
                "height": "36px"
            },
            TITLE: {
                "color": "var(--ood-text-heading)",
                display: 'block',
                "font-size": "28px",
                "line-height": "40px",
                "font-weight": "Medium",
                'margin-right': '0.25em',
                'text-align': 'left'
            },
            MORE: {
                "color": "var(--ood-text-inverse)",
                display: 'block',
                "background-color": "var(--ood-primary)",
                'margin-top': '0.5em',
                "text-align": "center",
                'font-size': '0.75em'
            },
            FLAG: {
                "color": "var(--ood-text-heading)",
                'right': "0.5em",
                'top': "0.2em",
                'text-align': "left",
                "font-size": '26px',
                "line-height": "36px",
                "opacity": 1,
                'position': 'absolute',
                'z-index': 10
            }
        },
        DataModel: {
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
            autoFontColor: {
                ini: false,
                caption: ood.getResText("DataModel.autoFontColor") || "自动字体颜色",
                action: function () {
                    this.boxing().refresh();
                }
            },
            iconFontSize: {
                ini: '1.5em',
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
        }
    }
});
