
ood.Class("ood.UI.CheckBox", ["ood.UI","ood.absValue"],{

    Initialize:function(){

        // compitable
        ood.UI.SCheckBox = ood.UI.CheckBox;
        var key="ood.UI.SCheckBox";
        ood.absBox.$type[key.replace("ood.UI.","")]=ood.absBox.$type[key]=key;
    },
    Instance:{
        iniProp: {
            caption: 'ri ri-checkbox-line',
            value: true
        },
        fireClickEvent:function(){
            this.getRoot().onClick();
            return this;
        },
        activate:function(){
            this.getSubNode('FOCUS').focus(true);
            return this;
        },
        _setCtrlValue:function(value){
            return this.each(function(profile){
               profile.getSubNode('MARK').tagClass('-checked', !!value);
            });
        },
        //update UI face
        _setDirtyMark:function(){
            return arguments.callee.upper.apply(this,['CAPTION']);
        },
        notifyExcel:ood.UI.Input.prototype.notifyExcel,
        // get control's fake cexcel cell value
        getExcelCellValue:ood.UI.Input.prototype.getExcelCellValue);
        });
        });
                
                // 为标记添加ARIA属性
                mark.attr({
                    'aria-hidden': 'true' // 隐藏装饰性图标
                });

                // 为说明文字添加适当的标签
                if (caption && !caption.isEmpty()) {
                    caption.attr({
                        'id': profile.serialId + '_label'
                    });
                    focus.attr('aria-labelledby', profile.serialId + '_label');
                }

                // 键盘导航支持
                focus.on('keydown', function(e) {
                    var key = e.keyCode;
                    // 空格键切换选中状态
                    if (key === 32) {
                        e.preventDefault();
                        profile.getRoot().onClick();
                    }
                });
            });
        }
    },
    Static:{
        Templates:{
            className:'{_className} ',
            style:'{_style} {_hAlign}',
            VALIGN:{
                $order:0,
                style:'{_vAlign}'
            },
            FOCUS:{
                tabindex: '{tabindex}',
                MARK:{
                    $order:0,
                    className:'{_iconPosCls} oodfont',
                    $fonticon:'ood-uicmd-check'
                },
                ICON:{
                    $order:1,
                    className:'oodcon {imageClass}  {picClass}',
                    style:'{backgroundImage}{backgroundPosition}{backgroundSize}{backgroundRepeat}{iconFontSize}{imageDisplay}{iconStyle}',
                    text:'{iconFontCode}' 
                },
                CAPTION:{
                    $order:2,
                    text:'{caption}'
                }
            }
        },
        Appearances:{
            KEY:{
                className: 'ood-checkbox'
            },
            MARK:{
                className: 'ood-checkbox-mark'
            },
            VALIGN: {
                className: 'ood-checkbox-valign'
            },
            FOCUS:{
                className: 'ood-checkbox-focus'
            },
            CAPTION:{
                className: 'ood-checkbox-caption'
            }
        },
        Behaviors:{
            HoverEffected:{KEY:'MARK',ICON:'ICON'},
            ClickEffected:{KEY:'MARK'},
            NavKeys:{FOCUS:1},
            onClick:function(profile, e, src){
                var p=profile.properties,b=profile.boxing();
                if(p.disabled)return false;
                if(p.readonly)return false;
                b.setUIValue(!p.$UIvalue,null,null,'click');
                if(profile.onChecked)b.onChecked(profile, e, p.$UIvalue);
                profile.getSubNode('FOCUS').focus(true);
            },
            FOCUS:{
                onKeydown:function(profile, e, src){
                    var key = ood.Event.getKey(e).key;
                    if(key ==' ' || key=='enter'){
                        profile.getRoot().onClick(true);
                        return false;
                    }
                }
            }
        },
        DataModel:{
            }
                }
            },
            
            value:false,
            expression:{
                ini:'',
                action:function () {
                }
            },
            hAlign:{
                ini:'left',
                listbox:['left','center','right'],
                action: function(v){
                    this.getRoot().css('textAlign',v);
                }
            },
            vAlign:{
                ini:'top',
                listbox:['top','middle','bottom'],
                action: function(v){
                    this.getSubNode('VALIGN').css('verticalAlign', v||'');
                }
            },
            iconPos:{
                ini:'left',
                listbox:['left','right'],
                action:function(v){
                    this.getSubNode("MARK").removeClass('ood-float-left ood-float-right').addClass('ood-float-'+v);
                }
            },
            image:{
                format:'image',
                action: function(v){
                    ood.UI.$iconAction(this);
                }
            },
            imagePos:{
                action: function(value){
                    this.getSubNode('ICON').css('backgroundPosition', value||'center');
                }
            },
            imageBgSize:{
                action: function(value){
                    this.getSubNode('ICON').css('backgroundSize', value||'');
                }
            },
            imageClass: {
                ini:'',
                action:function(v,ov){
                    ood.UI.$iconAction(this, 'ICON', ov);
                }
            },
            iconFontCode:{
                action:function(v){
                    ood.UI.$iconAction(this);
                }
            },
            caption:{
                ini:undefined,
                action: function(v){
                    v=(ood.isSet(v)?v:"")+"";
                    this.getSubNode('CAPTION').html(ood.adjustRes(v,true));
                }
            },
            excelCellId:{
                ini:"",
                action:function(){
                    this.boxing().notifyExcel(false);
                }
            }
        },
        EventHandlers:{
            onChecked:function(profile, e, value){},
            onGetExcelCellValue:function(profile, excelCellId, dftValue){}
        },

        _prepareData:function(profile){
            var data=arguments.callee.upper.call(this, profile);
            data._hAlign = 'text-align:'+data.hAlign+';';
            data._vAlign = 'vertical-align:'+(data.vAlign||'');
            data._iconPosCls = 'ood-float-'+data.iconPos;
            return data;
        },
        _ensureValue:function(profile, value){
            return value==="0"?false:!!value;
        }
    }
});
