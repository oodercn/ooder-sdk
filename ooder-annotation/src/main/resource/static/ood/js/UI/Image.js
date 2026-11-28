ood.Class("ood.UI.Image", "ood.UI", {

    Initialize: function () {
        var ns = this;
        ns._adjustItems = ood.absList._adjustItems;
        ns.prototype._prepareItems = function (a) {
            return a;
        };
    },
    Instance: {
        iniProp: {
            src:  "ri-image-line",
            IconFontSize:'3em'
        },
        fireClickEvent: function () {
            this.getRoot().onClick();
            return this;
        },
        getRate: function () {
            return parseFloat(this.get(0)._rate) || 1;
        },

        getUIValue: function () {

            return this.getSrc();
        },
        setUIValue: function (src) {
            this.setSrc(src);
        },
        getValue: function () {

            return this.getSrc();
        },
        setValue: function (src) {
            this.setSrc(src);
        } else if (theme === 'highcontrast') {
                    root.addClass('image-highcontrast');
                }
                
                // 确保基础样式类存在
                root.addClass('ood-image');
                
                // 保存主题设置
                localStorage.setItem('image-theme', theme);
                
                // 触发主题变化事件
                if (profile.onThemeChange) {
                    profile.onThemeChange(theme);
                }
            });
        }
        
        // 响应式断点配置
        setResponsiveBreakpoint: function(breakpoint) {
            return this.each(function(profile) {
                profile.properties.responsiveBreakpoint = breakpoint;
                profile.boxing().adjustLayout();
            });
        },
        
        // 启用键盘导航
        enableKeyboardNavigation: function() {
            return this.each(function(profile) {
                var root = profile.getRoot();
                root.attr('tabindex', '0');
                
                // 添加键盘事件监听
                root.on('keydown', function(e) {
                    if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault();
                        profile.boxing().fireClickEvent();
                    }
                });
            });
        },
        
        // 设置屏幕阅读器标签
        setScreenReaderLabel: function(label) {
            return this.each(function(profile) {
                profile.properties.ariaLabel = label;
                profile.getRoot().attr('aria-label', label);
            });
        });
        });
                
                // 如果没有alt属性，添加默认值
                if (!properties.alt || properties.alt === '') {
                    root.attr('alt', '图片');
                }
                
                // 支持键盘导航
                if (!properties.disabled) {
                    root.attr({
                        'tabindex': '0',
                        'aria-describedby': properties.tips ? profile.serialId + '_tips' : null
                    });
                }
            });
        }
    },
    Static: {
        IMGNODE: 1,
        Templates: {
            tagName: 'img',
            style: 'cursor:{cursor};{_style}',
            className: '{_className}',
            border: "0",
            src: ood.ini.img_bg,
            alt: "{alt}"
        },
        Behaviors: {
            HoverEffected: {KEY: 'KEY'},
            ClickEffected: {KEY: 'KEY'},
            DraggableKeys: ["KEY"],
            onError: function (profile, e, src) {
                profile.boxing().onError(profile);
            },
            onLoad: function (profile, e, src) {
                var img = ood.use(src).get(0), path;
                // for IE8 bug
                try {
                    path = img.src;
                } catch (e) {
                    return;
                }
                if (path != ood.ini.img_bg) {
                    var i = new Image();
                    i.onload = function () {
                        if (!profile || profile.destroyed) return;
                        var prop = profile.properties,
                            size = profile.box._adjust(profile, (prop.width === "" || prop.width == "auto") ? i.width : prop.width, (prop.height === "" || prop.height == "auto") ? i.height : prop.height);
                        if (profile.$afterLoad) profile.$afterLoad.apply(profile.host, [profile, path, size[0], size[1]]);
                        profile.boxing().afterLoad(profile, path, size[0], size[1]);
                        if (prop.dock != 'none')
                            profile.boxing().adjustDock();
                        i.onload = null;
                    }
                    // must after onload for IE<8 fix
                    i.src = path;
                    ood.Dom.fixPng(img);
                }
            },
            onClick: function (profile, e, src) {
                var p = profile.properties;
                if (p.disabled) return false;
                if (profile.onClick)
                    return profile.boxing().onClick(profile, e, src);
            },
            onDblclick: function (profile, e, src) {
                var p = profile.properties;
                if (p.disabled) return false;
                if (profile.onDblclick)
                    profile.boxing().onDblclick(profile, e, src);
            }
        },
        

        EventHandlers: {
            onClick: function (profile, e, src) {
            },
            onDblclick: function (profile, e, src) {
            },
            onError: function (profile) {
            },
            beforeLoad: function (profile) {
            },
            afterLoad: function (profile, path, width, height) {
            }
        },
        _adjust: function (profile, width, height) {
            var prop = profile.properties,
                src = profile.getRootNode(),
                us = ood.$us(profile),
                adjustunit = function (v, emRate) {
                    return profile.$forceu(v, us > 0 ? 'em' : 'px', emRate)
                };

            width = width ? profile.$px(width, null, true) : width;
            height = height ? profile.$px(height, null, true) : height;

            src.style.width = src.style.height = '';
            if (width > 0 && height > 0) {
                var r1 = prop.maxWidth / width,
                    r2 = prop.maxHeight / height,
                    r = r1 < r2 ? r1 : r2;
                if (r >= 1) r = 1;
                profile._rate = r;
                return [src.width = width * r, src.height = height * r];
            }
            return [0, 0];
        },
        DataModel: {
            }
                }
            },
            responsiveBreakpoint: {
                ini: 'md',
                listbox: ['sm', 'md', 'lg', 'xl'],
                action: function(value) {
                    this.boxing().adjustLayout();
                }
            },
            ariaLabel: {
                ini: '',
                action: function(value) {
                    this.getRoot().attr('aria-label', value);
                }
            },
            tabIndex: {
                ini: '0',
                action: function(value) {
                    this.getRoot().attr('tabindex', value);
                }
            },
            
            expression: {
                ini: '',
                action: function () {
                }
            },
            maxWidth: {
                ini: 800,
                action: function (v) {
                    var src = this.getRootNode(), prop = this.properties;
                    this.box._adjust(this, (prop.width === "" || prop.width == "auto") ? src.width : prop.width, (prop.height === "" || prop.height == "auto") ? src.height : prop.height);
                }
            },
            maxHeight: {
                ini: 600,
                action: function (v) {
                    var src = this.getRootNode(), prop = this.properties;
                    this.box._adjust(this, (prop.width === "" || prop.width == "auto") ? src.width : prop.width, (prop.height === "" || prop.height == "auto") ? src.height : prop.height);
                }
            },
            width: {
                ini: 'auto',
                action: function (v) {
                    var src = this.getRootNode(),
                        prop = this.properties,
                        i = new Image();
                    i.src = src.src;
                    this.box._adjust(this, (v === "" || v == "auto") ? i.width : v, (prop.height === "" || prop.height == "auto") ? i.height : prop.height);
                }
            },
            height: {
                ini: 'auto',
                action: function (v) {
                    var src = this.getRootNode(),
                        prop = this.properties,
                        i = new Image();
                    i.src = src.src;
                    this.box._adjust(this, (prop.width === "" || prop.width == "auto") ? i.width : prop.width, (v === "" || v == "auto") ? i.height : v);
                }
            },
            src: {
                format: 'image',
                ini: ood.ini.img_bg,
                linkage: ["activeItem"],
                //use asyn mode
                action: function (v) {
                    var self = this;
                    if (false !== self.boxing().beforeLoad(this))
                        ood.asyRun(function () {
                            var p = self.properties, r = self.getRoot(), src = ood.adjustRes(v);
                            if (p) {
                                if (r.attr('src') !== src) r.attr('src', src);
                            }

                        });
                    if (!self.$inner)
                        self.properties.activeItem = "";
                }
            },
            alt: {
                ini: "",
                action: function (v) {
                    this.getRoot().attr('alt', v);
                }
            },
            items: {
                ini: []
            },
            activeItem: {
                ini: "",
                linkage: ["src", "alt", "tips"],
                action: function (v) {
                    var items = this.properties.items,
                        i = ood.arr.subIndexOf(items, "id", "" + v),
                        item, ins = this.boxing(),
                        src = ood.ini.img_bg, alt, tips;
                    if ((i != -1) && (item = items[i])) {
                        src = item.image;
                        alt = item.alt || "";
                        tips = item.tips || "";
                    }
                    this.$inner = 1;
                    ins.setSrc(src, true);
                    delete this.$inner;
                    ins.setAlt(alt || "");
                    ins.setTips(tips || "");
                }
            },
            cursor: {
                ini: "auto",
                combobox: ["", "default", "text", "pointer", "move", "crosshair", "wait", "help", "e-resize", "ne-resize", "nw-resize", "n-resize", "se-resize", "sw-resize", "s-resize", "w-resize"],
                action: function (v) {
                    this.getRoot().css('cursor', v);
                }
            }
        }
    }
});