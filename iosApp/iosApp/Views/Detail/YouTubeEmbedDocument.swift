import Foundation

enum YouTubePlaybackFailure: Equatable {
    case ownerRestricted, unavailable, loadFailed

    init(playerError: Int) {
        switch playerError {
        case 101, 150: self = .ownerRestricted
        case 100: self = .unavailable
        default: self = .loadFailed
        }
    }
}

/// One selected video drives presentation, so the first opening cannot have an empty payload.
struct YouTubePlayerSelection: Identifiable, Equatable {
    let id: String
    let title: String
}

struct YouTubeEmbedDocument {
    let origin: URL
    let html: String

    init?(videoID: String, bundleIdentifier: String) {
        let appID = bundleIdentifier.lowercased()
        guard videoID.range(of: "^[A-Za-z0-9_-]{11}$", options: .regularExpression) == (videoID.startIndex..<videoID.endIndex),
              appID.range(of: "^[a-z0-9.-]+$", options: .regularExpression) == (appID.startIndex..<appID.endIndex),
              let origin = URL(string: "https://\(appID)") else { return nil }
        self.origin = origin
        html = """
        <!doctype html><html><head>
        <meta name="referrer" content="strict-origin-when-cross-origin">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <style>html,body,#player{height:100%;width:100%;margin:0;background:#000}iframe{display:block;border:0}</style>
        </head><body><div id="player"></div><script>
        var player;
        function notify(event,code){window.webkit.messageHandlers.trailer.postMessage({event:event,code:code||0});}
        function onYouTubeIframeAPIReady(){
          player=new YT.Player('player',{
            width:'100%',height:'100%',videoId:'\(videoID)',
            playerVars:{autoplay:1,playsinline:1,controls:1,fs:1,rel:0,origin:'\(origin.absoluteString)'},
            events:{
              onReady:function(){notify('ready');},
              onAutoplayBlocked:function(){notify('autoplayBlocked');},
              onError:function(e){notify('error',e.data);},
              onStateChange:function(e){
                if(e.data===YT.PlayerState.PLAYING){notify('playing');}
                if(e.data===YT.PlayerState.ENDED){player.stopVideo();player.destroy();notify('ended');}
              }
            }
          });
        }
        var script=document.createElement('script');
        script.src='https://www.youtube.com/iframe_api';
        script.onerror=function(){notify('error');};
        document.head.appendChild(script);
        </script></body></html>
        """
    }
}
