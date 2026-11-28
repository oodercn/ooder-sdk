ood.Class("ood.UI.FileUpload", "ood.UI", {
    iniProp: {dock: 'fill'},
    Instance: {
        setQueryData: function (data, path) {
            this.each(function (prf) {
                if (path) ood.set(prf.properties.params, (path || "").split("."), data);
                else prf.properties.params = data || {};
            });

        },

        reload: function (profile) {
            var src = this.getSrc(),
                uploadUrl = this.getUploadUrl(),
                host = profile.host,
                prepareFormData = this.getPrepareFormData(),
                params = this.getParams(), hash = {};
            if (!profile.$inDesign) {
                if (src && uploadUrl) {
                    if (host && prepareFormData) {
                        if (host.PAGECTX) {
                            ood.merge(hash, host.PAGECTX.getFormValues(), 'all');
                        } else {
                            ood.merge(hash, host.getData());
                        }
                    }
                    hash.uploadUrl = params.uploadUrl || uploadUrl;
                    for (key in params) {
                        if (key != 'uploadUrl') {
                            try {
                                var value = ood.adjustRes(params[key], true, 1, 1, null, {page: profile.module}, profile.module);
                                if (value) {
                                    hash[key] = ood.adjustRes(params[key], true, 1, 1, null, {page: profile.module}, profile.module)
                                }
                            } catch (e) {

                            }

                        }
                    }
                    var rulParams = ood.urlEncode(hash);
                    if (src.indexOf('?') > -1) {
                        src = src + "&" + rulParams;
                    } else {
                        src = src + "?" + rulParams;
                    }
                    profile.getSubNode("H5").attr("src", src);
                }
            }
            return src;
        } else if (theme === 'high-contrast') {
                    root.addClass('fileupload-hc');
                }
                
                // 保存主题设置
                localStorage.setItem('fileupload-theme', theme);
            });
        }// 切换主题
        toggleTheme: function() {
            const themes = ['light', 'dark', 'high-contrast'];
            const currentTheme = this.getTheme();
            const nextIndex = (themes.indexOf(currentTheme) + 1) % themes.length;
            this.setTheme(themes[nextIndex]);
            return this;
        }
        
    },

    Static: {
        Appearances: {
            KEY: {
                overflow: 'hidden'
            },
            H5: {
                position: 'absolute',
                left: '-1px',
                top: '-1px',
                'z-index': 1,
                'border': '1px solid var(--fileupload-border)'
            },
            COVER: {
                position: 'absolute',
                left: '-1px',
                top: '-1px',
                width: 0,
                height: 0,
                'z-index': 4,
                'opacity': '0.7'
            }
        },
        Templates: {
            tagName: 'div',
            className: '{_className}',
            style: '{_style}',
            H5: {
                tagName: 'iframe',
                src: '{src}',
                text: 'Your browser does not support the audio element.'
            },
            COVER: {
                tagName: 'div',
                style: "background-image:url(" + ood.ini.img_bg + ");"
            }
        },
        Behaviors: {
            HotKeyAllowed: false
        },
        DataModel: {
            }
                }
            },width: {
                $spaceunit: 1,
                ini: '40em'
            },
            height: {
                $spaceunit: 1,
                ini: '30em'
            },

            src: {
                ini: '/plugins/fileupload/uploadgrid.html',
                action: function (v) {
                    this.getSubNode("H5").attr("src", ood.adjustRes(v));
                }
            },

            prepareFormData: {
                ini: true
            },
            uploadUrl: {
                ini: 'upload/',
                action: function (v) {
                    //  this.getSubNode("H5").attr("uploadUrl", ood.adjustRes(v));
                }
            },
            params: {
                ini: {},
                action: function (v) {
                    this.getSubNode("H5").attr("params", v);
                }
            }

        },
        

        _prepareData: function (profile) {
            var data = arguments.callee.upper.call(this, profile), hash = {}, host = profile.host, ns = this, src;
            if (!profile.$inDesign) {
                if (data.prepareFormData) {
                    var event = function (module) {
                        profile.boxing().reload(profile);
                    };
                    if (profile.getModule()) {
                        profile.getModule().setEvents("afterShow", event, false);
                    } else {
                        src = profile.boxing().reload(profile);
                    }
                }
            }
            if (src) {
                data.src = src;
            } else if (data.src && data.uploadUrl) {
                hash.uploadUrl = data.params.uploadUrl || data.uploadUrl;
                var rulParams = ood.urlEncode(hash);
                data.src = data.src + "?" + rulParams;
            }
            return data;
        },

        EventHandlers: {

            uploadfile: function (profile, eventType, item, response) {
            }
            ,
            uploadfail: function (profile, eventType, item, response) {
            }
            ,
            uploadcomplete: function (profile, eventType, item, response) {
            }
            ,
            uploadprogress: function (profile, eventType, item, response) {

            }
        }
        ,
        _onresize: function (profile, width, height) {
            var H5 = profile.getSubNode('H5'),
                size = H5.cssSize(),
                prop = profile.properties,
                us = ood.$us(profile),
                adjustunit = function (v, emRate) {
                    return profile.$forceu(v, us > 0 ? 'em' : 'px', emRate)
                },

                // caculate by px
                ww = width ? profile.$px(width) : width,
                hh = height ? profile.$px(height) : height;

            if ((width && !ood.compareNumber(size.width, ww, 6)) || (height && !ood.compareNumber(size.height, hh, 6))) {
                // reset here
                if (width) {
                    H5.attr("width", ww).width(prop.width = adjustunit(ww));
                }
                if (height) {
                    H5.attr("height", hh).height(prop.height = adjustunit(hh));
                }
                if (profile.$inDesign || prop.cover) {
                    profile.getSubNode('COVER').cssSize({
                        width: width ? prop.width : null,
                        height: height ? prop.height : null
                    }, true);
                }
            }
        }
    }
});