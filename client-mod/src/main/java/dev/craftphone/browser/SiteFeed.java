package dev.craftphone.browser;

/**
 * Short videos (YouTube Shorts, TikTok) are made for a thumb: one notch of the mouse wheel shows the next or the previous
 * one, with the site's own button or swipe. Also answers the "open the app" window, which covers the video.
 */
final class SiteFeed {
    static final String SCRIPT = """
            (()=>{
              const youtube=/(^|\\.)youtube\\.com$/.test(location.hostname),tiktok=/(^|\\.)tiktok\\.com$/.test(location.hostname);
              if(top!==self||!youtube&&!tiktok)return;
              const NOTCH=100,REST_MS=500,SWIPE_MS=130;
              const button=down=>document.querySelector('[data-e2e="feed-navigation-'+(down?'next':'prev')+'"]');
              const swiper=()=>document.querySelector('.swiper-vertical')?.swiper;
              const feed=()=>tiktok?button(true)||swiper():/^\\/shorts\\b/.test(location.pathname)&&document.querySelector('shorts-carousel');
              // TikTok asks guests to log in, or for their interests, every few videos. Whoever turns the wheel wants the next video: its own X.
              const asking=()=>[...document.querySelectorAll('[data-e2e="login-modal"],[data-testid="tux-web-modal"]')]
                .find(w=>w.getBoundingClientRect().height&&getComputedStyle(w).visibility!=='hidden'&&w.ariaHidden!=='true'&&!w.querySelector('input,textarea,[contenteditable],[data-e2e^="comment"]'));
              const dismiss=w=>{
                const r=w.getBoundingClientRect(),x=[...w.querySelectorAll('svg')].find(s=>{const q=s.getBoundingClientRect();return q.left>r.right-90&&q.top<r.top+90});
                x?.closest('button,[role=button],[data-e2e*="close"]')?.click()??x?.parentElement?.click();
              };
              // Comments and windows on top of the video scroll as usual.
              const own=e=>{
                for(;e&&e!==document.body&&e!==document.documentElement;e=e.parentElement){
                  if(e.getAttribute('role')==='dialog')return true;
                  const s=getComputedStyle(e).overflowY;
                  if((s==='auto'||s==='scroll')&&e.scrollHeight>e.clientHeight+1&&!e.querySelector('video'))return true;
                }
                return false;
              };
              const swipe=by=>{
                const x=innerWidth/2,from=(innerHeight-by)/2,on=document.elementFromPoint(x,innerHeight/2),start=performance.now();
                const send=(type,y)=>{
                  const t=new Touch({identifier:1,target:on,clientX:x,clientY:y,pageX:x,pageY:y,screenX:x,screenY:y}),down=type==='touchend'?[]:[t];
                  on.dispatchEvent(new TouchEvent(type,{bubbles:true,cancelable:true,composed:true,touches:down,targetTouches:down,changedTouches:[t]}));
                };
                const step=now=>{
                  const p=Math.min(1,(now-start)/SWIPE_MS);
                  send('touchmove',from+by*p);
                  if(p<1)requestAnimationFrame(step);else send('touchend',from+by);
                };
                send('touchstart',from);
                requestAnimationFrame(step);
              };
              // At the last video TikTok's button is off until the next ones have loaded.
              const turn=(down,tries)=>{
                const b=button(down);
                if(b&&b.disabled&&down&&tries)setTimeout(turn,100,down,tries-1);
                else if(b)b.click();
                else if(swiper())down?swiper().slideNext():swiper().slidePrev();
                else swipe((down?-1:1)*innerHeight/2);
              };
              let sum=0,last=0;
              addEventListener('wheel',e=>{
                const window=tiktok&&asking();
                if(e.ctrlKey||!feed()||!window&&own(e.target))return;
                e.preventDefault();
                e.stopImmediatePropagation();
                const now=Date.now();
                if(now-last<REST_MS){sum=0;return}
                sum+=e.deltaY;
                if(Math.abs(sum)<NOTCH)return;
                const down=sum>0;
                sum=0;
                last=now;
                if(window)dismiss(window);
                turn(down,20);
              },{capture:true,passive:false});
              // "Open the app" covers the video and stops it from being scrolled: answered with its own "Not now" or X.
              const css=document.createElement('style');
              css.textContent='[data-e2e="fyp-launch-popup"],[class*="DivOpenTikTokButtonWrapper"]{display:none!important}';
              const tidy=()=>{
                if(tiktok&&document.documentElement&&!css.isConnected)document.documentElement.append(css);
                document.querySelectorAll('[data-e2e="bottom-cta-cancel-btn"]').forEach(b=>b.click());
                document.querySelectorAll('yt-enforcement-message-view-model').forEach(m=>{
                  if(m.querySelector('a[href^="intent:"]'))m.querySelector('.enforcementMessageViewModelDismissButton button')?.click();
                });
              };
              tidy();
              new MutationObserver(tidy).observe(document,{childList:true,subtree:true});
            })()""";

    private SiteFeed() {}
}
