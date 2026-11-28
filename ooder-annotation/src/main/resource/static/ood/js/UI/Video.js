ood.Class("ood.UI.Video", "ood.UI.Audio",{
    Instance:{
        // Video-specific methods
        enterFullscreen: function() {
            return this.each(function(profile) {
                var h5 = profile.getSubNode('H5').get(0);
                if (h5 && h5.requestFullscreen) {
                    h5.requestFullscreen();
                } else if (h5 && h5.webkitRequestFullscreen) {
                    h5.webkitRequestFullscreen();
                } else if (h5 && h5.mozRequestFullScreen) {
                    h5.mozRequestFullScreen();
                } else if (h5 && h5.msRequestFullscreen) {
                    h5.msRequestFullscreen();
                }
            });
        },
        
        exitFullscreen: function() {
            if (document.exitFullscreen) {
                document.exitFullscreen();
            } else if (document.webkitExitFullscreen) {
                document.webkitExitFullscreen();
            } else if (document.mozCancelFullScreen) {
                document.mozCancelFullScreen();
            } else if (document.msExitFullscreen) {
                document.msExitFullscreen();
            }
            return this;
        },
        
    });
    },
            


    // Get current theme
    Static:{
        Templates:{
            tagName:'div',
            crossOrigin:  'anonymous',
            className:'{_className}',
            style:'{_style}',
            H5:{
                tagName:'video',
                autoplay:'{_autoplay}',
                controls:'{_controls}',
                loop:'{_loop}',
                muted:'{_muted}',
                type:'application/x-mpegURL',
                preload:'{preload}',
                volume:'{volume}',
                src:'{src}',
                width:'{width}',
                height:'{height}',
                text:'Your browser does not support the video element.'
            },
            CANVAS:{
                tagName:'canvas',
                style:"background-image:url("+ood.ini.img_bg+");"
            },
            COVER:{
                tagName:'div',
                style:"background-image:url("+ood.ini.img_bg+");"
            }
        },
        DataModel:{
            // Modern properties
            theme: {
                ini: 'dark',
                listbox: ['light', 'dark', 'high-contrast'],
                action: function(value) {
                    this.boxing().setTheme(value);
                }
            }
                }
            },
            
            width:{
                $spaceunit:1,
                ini:'34em'
            },
            height:{
                $spaceunit:1,
                ini:'25em'
            },
            poster:{
                format:'image',
                ini: '',
                action:function(v){
                    this.getSubNode("H5").attr("poster", v||null);
                }
            }
        },
    }
});