ood.Class("ood.UI.Label", "ood.UI", {
    iniProp: {
        caption:  "文本标签"
    },
    Initialize: function () {
        // compitable
        ood.UI.SLabel = ood.UI.Label;
        var key = "ood.UI.SLabel";
        ood.absBox.$type[key.replace("ood.UI.", "")] = ood.absBox.$type[key] = key;
    },
    Instance: {
        fireClickEvent: function () {
            this.getRoot().onClick();
            return this;
        },
        // calculate the formula, and apply to the control
        _applyExcelFormula: function (cellsMap) {
            var profile = this.get(0), prop = profile.properties, f, value;
            if (f = prop.excelCellFormula) {
                value = ood.ExcelFormula.calculate(f, cellsMap);
                if (ood.isSet(value)) {
                    if (profile.beforeApplyExcelFormula && false === profile.beforeApplyExcelFormula(profile, prop.excelCellFormula, value)) {
                    } else {
                        this.setCaption(value, true);
                        if (profile.afterApplyExcelFormula) profile.afterApplyExcelFormula(profile, prop.excelCellFormula, value);
                    }
                }
            }
        });
                    icon.css({
                        'color': '#cccccc'
                    });
                } else {
                    // 浅色模式样式
                    root.removeClass('label-dark');
                    caption.css({
                        'color': ''
                    });
                    icon.css({
                        'color': ''
                    });
                }
                
                // 保存主题设置
                localStorage.setItem('label-theme', theme);
            });
        }

        });
                
                // 为图标添加ARIA属性
                if (icon && !icon.isEmpty()) {
                    icon.attr({
                        'aria-hidden': 'true' // 隐藏装饰性图标
                    });
                }

                // 如果是时钟模式，添加适当的标签
                if (properties.clock) {
                    root.attr({
                        'role': 'timer',
                        'aria-label': '时钟显示',
                        'aria-live': 'polite'
                    });
                }
            });
        }
    },
    Static: {
        Templates: {
            tagName: "label",
            className: '{_className}',
            style: '{_hAlign};{_style}',
            VALIGN: {
                $order: 0,
                style: '{_vAlign}'
            },
            ICON: {
                $order: 1,
                className: 'oodcon {imageClass} {picClass}',
                style: '{backgroundImage}{backgroundPosition}{backgroundSize}{backgroundRepeat}{iconFontSize}{_fc}{imageDisplay}{iconStyle}',
                text: '{iconFontCode}',
                'color': 'var(--ood-text-muted)'
            },
            CAPTION: {
                $order: 2,
                text: '{caption}',
                style: '{_fc}{_fw}{_fs}{_ff}',
                'font-size': 'var(--ood-font-size-md)',
                'color': 'var(--ood-text)'
            }
        },
        Appearances: {
            VALIGN: {
                'font-size': 0,
                width: 0,
                display: 'inline-block',
                height: '100%'
            },
            
            // 暗黑模式样式
            'label-dark ICON': {
                'color': 'var(--ood-dark-text-muted) !important'
            },
            'label-dark CAPTION': {
                'color': 'var(--ood-dark-text) !important'
            }
        },
        DataModel: {
            }
                }
            },
            
            expression: {
                ini: '',
                caption: ood.getResText("DataModel.expression") || "表达式",
                action: function () {
                }
            },
            caption: {
                ini: null,
                caption: ood.getResText("DataModel.title") || "标题",
                action: function (v) {
                    var prf = this;
                    if (!prf.properties.clock) {
                        v = (ood.isSet(v) ? v : "") + "";
                        prf.getSubNode("CAPTION").html(ood.adjustRes(v, true));
                    }
                }
            },
            clock: {
                ini: '',
                caption: ood.getResText("DataModel.clock") || "时钟",
                combobox: ['hh : mm : ss', 'hh - mm : ss'],
                action: function (v) {
                    var prf = this, timer;
                    if (v && !prf._timer) {
                        timer = prf._timer = new ood.Timer();
                        var f = timer.get(0).$onTime = function () {
                            if (!prf.destroyed)
                                prf.getSubNode("CAPTION").html(ood.Date.format(new Date, prf.properties.clock));
                        };
                        f();
                    } else if (!v && prf._timer) {
                        prf._timer.destroy();
                        prf._timer = null;
                        prf.boxing().setCaption(prf.properties.caption, true);
                    }
                }
            },
            image: {
                format: 'image',
                caption: ood.getResText("DataModel.image") || "图像",
                action: function (v) {
                    ood.UI.$iconAction(this);
                }
            },
            imagePos: {
                ini: '',
                caption: ood.getResText("DataModel.imagePosition") || "图像位置",
                action: function (value) {
                    this.getSubNode('ICON').css('backgroundPosition', value || 'center');
                }
            },
            imageBgSize: {
                ini: '',
                caption: ood.getResText("DataModel.imageBgSize") || "图像背景大小",
                action: function (value) {
                    this.getSubNode('ICON').css('backgroundSize', value || '');
                }
            },
            imageClass: {
                ini: '',
                caption: ood.getResText("DataModel.imageClass") || "图像类",
                action: function (v, ov) {
                    ood.UI.$iconAction(this, 'ICON', ov);
                }
            },
            iconFontCode: {
                ini: '',
                caption: ood.getResText("DataModel.iconFontCode") || "图标字体代码",
                action: function (v) {
                    ood.UI.$iconAction(this);
                }
            },
            iconFontColor: {
                ini: '',
                type: "color",
                caption: ood.getResText("DataModel.iconFontColor") || "图标字体颜色",
                action: function (value) {
                    this.getRoot().css('color', value);
                }
            },
            hAlign: {
                ini: 'right',
                caption: ood.getResText("DataModel.hAlign") || "水平对齐",
                listbox: ['left', 'center', 'right'],
                action: function (v) {
                    this.getRoot().css('textAlign', v || '');
                }
            },
            vAlign: {
                ini: 'top',
                caption: ood.getResText("DataModel.vAlign") || "垂直对齐",
                listbox: ['top', 'middle', 'bottom'],
                action: function (v) {
                    this.getSubNode('VALIGN').css('verticalAlign', v || '');
                }
            },
            fontColor: {
                caption: ood.getResText("DataModel.fontColor") || "字体颜色",
                value: ood.UI.Button.$DataModel.fontColor
            },
            fontSize: {
                caption: ood.getResText("DataModel.fontSize") || "字体大小",
                value: ood.UI.Button.$DataModel.fontSize
            },
            fontWeight: {
                caption: ood.getResText("DataModel.fontWeight") || "字体粗细",
                value: ood.UI.Button.$DataModel.fontWeight
            },
            fontFamily: {
                caption: ood.getResText("DataModel.fontFamily") || "字体",
                value: ood.UI.Button.$DataModel.fontFamily
            },
            excelCellFormula: {
                ini: "",
                caption: ood.getResText("DataModel.excelCellFormula") || "Excel单元格公式",
                action: function (v) {
                    var prf = this, m,
                        prop = prf.properties;
                    if (v && ood.ExcelFormula.validate(v)) {
                        if (prf.host && (m = prf.host['ood.Module'])) {
                            m.applyExcelFormula(prf);
                        }
                    }
                }
            }
        },
        Behaviors: {
            HoverEffected: {KEY: 'KEY', ICON: 'ICON'},
            onClick: function (profile, e, src) {
                var p = profile.properties;
                if (p.disabled) return false;
                if (profile.onClick)
                    return profile.boxing().onClick(profile, e, src);
            }
        },
        EventHandlers: {
            onClick: function (profile, e, src) {
            },
            beforeApplyExcelFormula: function (profile, excelCellFormula, value) {
            },
            afterApplyExcelFormula: function (profile, excelCellFormula, value) {
            }
        },
        

        _prepareData: function (profile, data) {
            data = arguments.callee.upper.call(this, profile, data);
            var v;
            if (data.caption) data.caption = ood.adjustVar(data.caption);
            if (data.clock) data.caption = '';
            if (v = data.iconFontColor) data._ic = 'color:var(--' + v + ');';
            if (v = data.fontSize) data._fs = 'font-size:' + v + ';';
            if (v = data.fontWeight) data._fw = 'font-weight:' + v + ';';
            if (v = data.fontColor) data._fc = 'color:var(--' + v + ');';
            if (v = data.fontFamily) data._ff = 'font-family:' + v + ';';
            data._hAlign = 'text-align:' + (data.hAlign || '');
            data._vAlign = 'vertical-align:' + (data.vAlign || '');
            return data;
        }
    }
});
