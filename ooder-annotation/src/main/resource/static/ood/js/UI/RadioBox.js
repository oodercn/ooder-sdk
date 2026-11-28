ood.Class("ood.UI.RadioBox", "ood.UI.List", {
        Initialize: function () {
            //modify default template for shell
            var t = this.getTemplate();
            t.className = '{_className}';
            t.ITEMS.className = '{_bordertype}';
            t.$submap = {
                items: {
                    ITEM: {
                        className: 'ood-showfocus {_itemRow} {itemClass} {disabled} {readonly}',
                        style: '{itemStyle}{_itemDisplay}',
                        tabindex: '{_tabindex}',
                        MARK: {
                            $order: 0,
                            className: 'oodfont',
                            $fonticon: '{_fi_markcls}'
                        },
                        ICON: {
                            $order: 1,
                            className: 'oodcon {imageClass}  {picClass}',
                            style: '{backgroundImage}{backgroundPosition}{backgroundSize}{backgroundRepeat}{iconFontSize}{imageDisplay}{iconStyle}',
                            text: '{iconFontCode}'
                        },
                        CAPTION: {
                            text: '{caption}',
                            $order: 2
                        }
                    }
                }
            };
            this.setTemplate(t);
        },
        Instance: {

            iniProp: {
                items: [
                    {id: 'option1', caption: '选项1', value: '1'},
                    {id: 'option2', caption: '选项2', value: '2'},
                    {id: 'option3', caption: '选项3', value: '3'},
                    {id: 'option4', caption: '选项4', value: '4', disabled: true}
                ],

            value: 'option1',
            checkBox: true,
            selMode: "multibycheckbox"
            , caption: ood.getRes('RAD.widgets.selection') || "选择"
        },
        },

    },
    Static
:
{
    _DIRTYKEY:'MARK',
        _ITEMMARKED
:
    true,
        Appearances
:
    {
        ITEM:{
            className: 'ood-radiobox-item'
        }
    ,
        'ITEM-checked'
    :
        {
            className: 'ood-radiobox-item-checked'
        }
    ,
        CAPTION:{
            className: 'ood-radiobox-caption'
        }
    ,
        ITEMS:{
            className: 'ood-radiobox-items'
        }
    ,
        MARK:{
            className: 'ood-radiobox-mark'
        }
    }
,
    DataModel:{
        }
    
            }
        }
    ,

        expression:{
            ini:'',
                action
        :

            function () {
            }
        }
    ,
        tagCmds:null,
            borderType
    :
        {
            ini:'none'
        }
    ,
        checkBox:{
            ini:false,
                action
        :

            function (v) {
                this.getSubNode('MARK', true).replaceClass(v ? /(uicmd-radio)|(\s+uicmd-radio)/g : /(^uicmd-check)|(\s+uicmd-check)/g, v ? ' ood-uicmd-check' : ' ood-uicmd-radio');
            }
        }
    }
,
    Behaviors:{
        HoverEffected:{
            ITEM:null, MARK
        :
            'MARK'
        }
    ,
        ClickEffected:{
            ITEM:null, MARK
        :
            'MARK'
        }
    }
,
    EventHandlers:{
        onCmd:null
    }
,
    _prepareItem:function (profile, item) {
        item._fi_markcls = profile.properties.checkBox ? 'ood-uicmd-check' : 'ood-uicmd-radio';
        item._itemRow = profile.properties.itemRow ? 'ood-item-row' : '';
    }
,


}
});