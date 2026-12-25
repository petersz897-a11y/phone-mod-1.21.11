package dev.craftphone.browser;

/**
 * YouTube starts at 240p for a phone and climbs slowly. This sets the player's own quality setting, the one behind its
 * gear button: 1080p in the phone, up to 4K when a video fills the window. When a video stalls it goes one step down and
 * stays there for an hour (the browser's own estimate of the connection is far off at first, so it is not asked). A quality
 * the player picked is left alone.
 */
final class SiteQuality {
    static final String SCRIPT = """
            (()=>{
              if(top!==self||!/(^|\\.)youtube\\.com$/.test(location.hostname))return;
              const KEY='yt-player-quality',OURS='craftphone-quality',CAP='craftphone-quality-step';
              const STALL_MS=6000,STALLS=3,WITHIN_MS=60000,CALM_MS=8000,HOUR=36e5;
              const NAMES={720:'hd720',1080:'hd1080',1440:'hd1440',2160:'hd2160'},STEPS=[0,720,1080,1440,2160];
              const store=localStorage,player=()=>{const p=document.getElementById('movie_player');return p&&p.setPlaybackQualityRange?p:null};
              const stored=()=>{try{return String(JSON.parse(JSON.parse(store[KEY]).data).quality)}catch(e){return ''}};
              const free=()=>store[OURS]?stored()===store[OURS]:!store[KEY];
              const cap=()=>{const [q,t]=(store[CAP]||'').split('@');return Date.now()-t<HOUR?+q:2160};
              const wish=()=>{
                const h=Math.min(innerHeight,innerWidth*9/16)*devicePixelRatio;
                return Math.min(cap(),!document.fullscreenElement?1080:h>1500?2160:h>1100?1440:1080);
              };
              let stalls=[],changed=0;
              const apply=()=>{
                if(!free()||(navigator.connection&&navigator.connection.saveData))return;
                const q=wish(),p=player(),name=NAMES[q]||'auto';
                store[OURS]=q;
                changed=Date.now();
                if(p)p.setPlaybackQualityRange(name,name);
                else store[KEY]=JSON.stringify({data:JSON.stringify({quality:q,previousQuality:q}),expiration:Date.now()+3e10,creation:Date.now()});
              };
              const safely=f=>(...a)=>{try{f(...a)}catch(e){}}; // storage may be off; the page must not notice
              safely(apply)();
              let soon;
              const later=()=>{clearTimeout(soon);soon=setTimeout(safely(apply),500)}; // once the size has settled
              addEventListener('fullscreenchange',later);
              addEventListener('resize',()=>{if(document.fullscreenElement)later()});
              // A stall is a stop in the middle of playing, or a picture that doesn't come at all. Not the short wait at the
              // start of a video, after a jump, after changing the quality, in a tab nobody looks at, or in the moving previews
              // of the home page, which stop and start all the time.
              const opened=()=>/^\\/(watch|shorts|live)\\b/.test(location.pathname);
              addEventListener('waiting',safely(e=>{
                const v=e.target,at=v.currentTime,src=v.currentSrc;
                if(v.seeking||document.hidden||!opened()||!free())return;
                stalls=stalls.filter(t=>Date.now()-t<WITHIN_MS);
                if(at>1&&Date.now()-changed>CALM_MS)stalls=[...stalls,Date.now()];
                setTimeout(safely(()=>{
                  const stuck=v.readyState<3&&!v.paused&&!v.ended&&v.currentTime===at&&v.currentSrc===src&&!document.hidden&&opened();
                  if(!free()||(!stuck&&stalls.length<STALLS))return;
                  stalls=[];
                  store[CAP]=STEPS[Math.max(0,STEPS.indexOf(wish())-1)]+'@'+Date.now();
                  apply();
                }),STALL_MS);
              }),true);
            })()""";

    private SiteQuality() {}
}
