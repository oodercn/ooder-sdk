ood.Class("ood.UI.Audio", "ood.UI",{
    Instance:{
        play:function(){
            var v = this.getSubNode("H5"), vn = v.get(0);if(vn&&this.getSrc())vn.play();
        },
        pause:function(){
            var v = this.getSubNode("H5"), vn = v.get(0);if(vn&&this.getSrc())vn.pause();
        },
        load:function(){
            var v = this.getSubNode("H5"), vn = v.get(0);if(vn&&this.getSrc())vn.load();
        },
        canPlayType:function(type){
            var v = this.getSubNode("H5"), vn = v.get(0);if(vn) return vn.canPlayType(type);
        }
    },
    Static:{
        _MEDIA_EVENTS: "loadstart progress durationchange seeked seeking timeupdate playing canplay canplaythrough volumechange ratechange loadedmetadata loadeddata play pause ended".split(" "),
        Appearances:{
            KEY:{
                position: 'relative',
                display: 'inline-block',
                overflow: 'hidden',
                'border-radius': '6px',
                'box-shadow': 'var(--ood-shadow)',
                transition: 'box-shadow 0.3s ease',
                className: 'ood-audio'
            },
            'KEY:hover': {
                'box-shadow': 'var(--ood-shadow-md)'
            },
            H5:{
                display: 'block',
                width: '100%',
                outline: 'none',
                className: 'ood-audio-controls'
            },
            COVER:{
                position: 'absolute',
                left: 0,
                top: 0,
                width: '100%',
                height: '100%',
                'background-size': 'cover',
                'background-position': 'center',
                'pointer-events': 'none',
                className: 'ood-audio-cover'
            }
        },
        Templates:{
            tagName:'div',
            className:'{_className}',
            style:'{_style}',
            H5:{
                tagName:'audio',
                crossOrigin:  'anonymous',
                autoplay:'{_autoplay}',
                controls:'{_controls}',
                loop:'{_loop}',
                muted:'{_muted}',

                preload:'{preload}',
                volume:'{volume}',
                src:'{src}',
                text:'Your browser does not support the audio element.'
            },
            COVER:{
                tagName:'div'
            }
        },
        Behaviors:{
            HotKeyAllowed:false
        },
        DataModel:{
            width:{
                $spaceunit:1,
                ini:'18em'
            },
            height:{
                $spaceunit:1,
                ini:'5em'
            },
            src:{
                format:'media',
                ini:'',
                action:function(v){
                    this.getSubNode("H5").attr("src", ood.adjustRes(v));
                }
            },
            cover:false,
            controls:{
                ini: true,
                action:function(v){
                    this.getSubNode("H5").attr("controls", v?'controls':null);
                }
            },
            preload:{
                ini: "none",
                listbox:["none", "metadata", "auto" ],
                action:function(v){
                    this.getSubNode("H5").attr("preload", (!v||v=='none')?null:v);
                }
            },
            loop:{
                ini: false,
                action:function(v){
                    this.getSubNode("H5").attr("loop", v?'loop':null);
                }
            },
            muted:{
                ini: false,
                action:function(v){
                    this.getSubNode("H5").attr("muted", v?'muted':null);
                }
            },
            volume:{
                ini: 1,
                action:function(v){
                    var el = this.getSubNode("H5").get(0);
                    if (el) el.volume = Math.max(0, Math.min(1, parseFloat(v) || 0));
                }
            },
            autoplay:{
                ini: false,
                action:function(v){
                    this.getSubNode("H5").attr("autoplay", v?'autoplay':null);
                }
            }
        },
        
        _prepareData:function(profile){
            var data=arguments.callee.upper.call(this, profile);
            if(data.autoplay)data._autoplay = "autoplay";
            if(data.controls)data._controls = "controls";
            if(data.loop)data._loop = "loop";
            if(data.muted)data._muted = "muted";
            return data;
        },
        EventHandlers:{
            onMediaEvent:function(profile, eventType, params){},
            onPlay: null,
            onPause: null,
            onEnded: null,
            onTimeUpdate: null,
            onVolumeChange: null,
            onLoadedMetadata: null
        },
        _onresize:function(profile,width,height){
            var H5=profile.getSubNode('H5'), 
                size=H5.cssSize(),
                prop=profile.properties,
                us = ood.$us(profile),
                adjustunit = function(v,emRate){return profile.$forceu(v, us>0?'em':'px', emRate)},

                // caculate by px
                ww=width?profile.$px(width):width, 
                hh=height?profile.$px(height):height;

            if( (width && !ood.compareNumber(size.width,ww,6)) || (height && !ood.compareNumber(size.height,hh,6)) ){
                // reset here
                if(width){
                    H5.attr("width", ww).width(prop.width=adjustunit(ww));
                }
                if(height){
                    H5.attr("height", hh).height(prop.height=adjustunit(hh));
                }
                if(profile.$inDesign || prop.cover){
                    profile.getSubNode('COVER').cssSize({
                        width:width?prop.width:null,
                        height:height?prop.height:null
                    },true);
                }
            }
        }
    }
});