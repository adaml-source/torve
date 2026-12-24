import SwiftUI
import shared

/// The decoder stays mounted. Both layers use the same rectangle, including on rotation.
struct LivePlayerLayout {
    let size: CGSize
    let guide: Bool
    var tablet: Bool { landscape && size.width >= 880 && size.height >= 580 }
    var landscape: Bool { size.width > size.height }
    var side: Bool { landscape && (!tablet || !guide) }
    var rail: CGFloat { tablet && !guide ? min(228, size.width * 0.19) : 0 }
    var video: CGRect {
        let w = size.width, h = size.height
        if side {
            let width = min(w * (tablet ? 0.38 : 0.40), max(1,h - 116) * 16/9)
            return CGRect(x:w-width-20,y:tablet ? 78:24,width:width,height:width*9/16)
        }
        let width = min(w, h * (tablet ? 0.32 : 0.31) * 16/9)
        return CGRect(x:tablet ? w-width-24 : (w-width)/2,y:tablet ? 30:0,width:width,height:width*9/16)
    }
}

struct ApplePlayerLivePanel: View {
    @ObservedObject var engine: ApplePlaybackEngine
    @Binding var grid: Bool
    var close: () -> Void
    @StateObject private var wrapper = ChannelsViewModelWrapper()
    @State private var group: String?
    @State private var rows: [EnrichedChannel] = []
    @State private var query = ""
    @State private var searching = false
    @State private var hasGuide = false
    @State private var loading = true
    @State private var retry = 0
    @State private var failed = false
    @State private var favorites = Set<String>()
    private var channel: Channel? { engine.liveChannel ?? wrapper.state.selectedChannel }
    private var live: iOSPlaybackSession { .shared }
    private var playlist: String { wrapper.state.selectedPlaylistId ?? channel?.playlistId ?? "" }
    private var selected: String { group ?? wrapper.state.selectedGroup ?? channel?.groupTitle ?? "" }
    private var groups: [String] {
        wrapper.state.categories.map(\.name).filter {
            !wrapper.state.hiddenCategories.contains($0) && !$0.hasPrefix("VOD:")
        }
    }
    private var scope: String {
        [AppleViewModels.shared.nativeFeatures().owner(),playlist,selected, String(retry),
         String(wrapper.state.isLoadingChannels),String(wrapper.isRefreshingGuide)].joined(separator:"|")
    }
    private var visible: [EnrichedChannel] {
        query.isEmpty ? rows : rows.filter { $0.channel.name.localizedCaseInsensitiveContains(query) }
    }
    private func load() async {
        let key = scope
        guard !playlist.isEmpty else { loading = false; return }
        let category = selected
        var items = wrapper.viewModel.getDisplayChannels()
        if !category.isEmpty && (category != wrapper.state.selectedGroup || items.isEmpty) {
            do {
                items = try await wrapper.viewModel.getCategoryBrowseChannels(playlistId:playlist,categoryName:category)
            } catch {
                if !Task.isCancelled && key == scope { loading=false;failed=true }
                return
            }
        }
        guard !Task.isCancelled, key == scope else {return}
        var seen = Set<String>()
        rows = items.filter {
            let station = $0.channel
            return (station.playlistId.isEmpty || station.playlistId == playlist) &&
                AppleChannelBrowsePolicy.shared.isDisplayable(channel:station) &&
                seen.insert(station.appleBrowseID).inserted
        }
        favorites = Set(rows.filter { $0.channel.isFavorite }.map(\.channel.appleBrowseID))
        failed=false;loading=false
    }
    private func choose(_ name:String) {
        guard name != selected else {return}
        rows=[];query="";loading=true;failed=false;group=name
    }
    private func tune(_ station:Channel,_ address:String) {
        guard station.playlistId.isEmpty || station.playlistId == playlist else {return}
        if let group, group != wrapper.state.selectedGroup { wrapper.selectGroup(group) }
        if address != station.url { live.playChannel(station,replayURL:address) }
        else if live.hasPendingChannel || station.url != channel?.url || !engine.isLiveEdge { live.playChannel(station) }
        close()
    }
    private func favorite(_ station:Channel) {
        if favorites.contains(station.appleBrowseID) { favorites.remove(station.appleBrowseID) }
        else { favorites.insert(station.appleBrowseID) }
        wrapper.toggleFavorite(station)
    }
    private var toolbar:some View {
        HStack(spacing:8) {
            ForEach([false,true],id:\.self) { mode in
                Button {
                    if mode { hasGuide=true }
                    grid=mode
                } label: {
                    Label(mode ? "Guide":"Channels",systemImage: mode ? "rectangle.split.3x3":"list.bullet")
                        .font(.subheadline.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.74)
                        .frame(minHeight:44)
                        .foregroundStyle(grid == mode ? AppleAccessTheme.accent : .white)
                        .overlay(alignment:.bottom) {
                            if grid == mode { Capsule().fill(AppleAccessTheme.accent).frame(height:3) }
                        }
                }.accessibilityAddTraits(grid == mode ? .isSelected : [])
            }
            Spacer(minLength:0)
            Button { searching.toggle(); if !searching { query="" } } label: {
                Image(systemName:searching ? "xmark":"magnifyingglass").frame(width:44,height:44)
            }.accessibilityLabel("Search this group")
            Menu {
                if let channel {
                    Button(favorites.contains(channel.appleBrowseID) ? "Remove favorite":"Favorite channel",systemImage:"star") {favorite(channel)}
                    if !engine.isLiveEdge {
                        Button("Return to live",systemImage:"dot.radiowaves.left.and.right") { tune(channel,channel.url) }
                    }
                }
                Button("Previous channel",systemImage:"backward.end") { live.changeChannel(direction:-1) }
                Button("Next channel",systemImage:"forward.end") { live.changeChannel(direction:1) }
                Picker("Audio output",selection:Binding(get:{wrapper.state.liveAudioOutputMode},set:{mode in
                    wrapper.viewModel.setLiveAudioOutputMode(mode:mode);engine.refreshLiveAudio()
                })) {
                    Text("Automatic").tag(LiveAudioOutputMode.auto_)
                    Text("Compatible").tag(LiveAudioOutputMode.preferCompatible)
                    Text("Stereo").tag(LiveAudioOutputMode.forceStereoPcm)
                }.accessibilityIdentifier("player.live.audio")
                Button("Refresh guide",systemImage:"arrow.clockwise") { wrapper.refreshGuide();retry += 1 }
                    .disabled(!wrapper.canRefreshGuide)
            } label:{Image(systemName:"ellipsis").frame(width:44,height:44)}.accessibilityLabel("More")
        }.padding(.horizontal,14).accessibilityIdentifier("player.live.tabs")
    }
    private func groupName(_ value:String) -> String {
        value.isEmpty ? "All channels" : ChannelBrowseLabels.group(value,country:channel?.tvgCountry)
    }
    private var groupRail: some View {
        VStack(alignment:.leading) {
            Text("Groups").font(.headline).foregroundStyle(.secondary).padding(.leading,16).frame(height:44)
            ScrollView {
                LazyVStack(spacing:4) {
                    ForEach(groups,id:\.self) { name in
                        Button { choose(name) } label: {
                            Text(groupName(name)).lineLimit(2).frame(maxWidth:.infinity,minHeight:48,alignment:.leading)
                                .padding(.horizontal,14).background(selected == name ? AppleAccessTheme.accent.opacity(0.14):Color.clear)
                                .foregroundStyle(selected == name ? AppleAccessTheme.accent : .white)
                        }
                    }
                }
            }
        }.background(.white.opacity(0.045))
    }
    private func station(_ item:EnrichedChannel) -> some View {
        let station=item.channel
        let label=ChannelBrowseLabels.channel(station,country:station.tvgCountry)
        let playing=station.appleBrowseID==channel?.appleBrowseID
        return Button { tune(station,station.url) } label: {
            HStack(spacing:10) {
                VStack(spacing:3) {
                    ChannelMark(channel:station,name:label.name,size:32)
                    if let number=station.channelNumber { Text(number.stringValue).font(.caption2).foregroundStyle(.secondary) }
                }.frame(width:42)
                VStack(alignment:.leading,spacing:4) {
                    Text(label.name).font(.subheadline.weight(.semibold)).lineLimit(2)
                    if let quality=label.quality {Text(quality).font(.caption).foregroundStyle(.secondary)}
                }.frame(width:86,alignment:.leading)
                AppleLiveListing(channel:station,viewModel:wrapper.viewModel)
                    .id(station.appleBrowseID + String(wrapper.isRefreshingGuide))
                Image(systemName:playing ? "speaker.wave.2.fill" : "play.fill").font(.caption)
            }.foregroundStyle(playing ? AppleAccessTheme.accent : .white)
                .frame(minHeight:62).padding(.horizontal,14).padding(.vertical,4).contentShape(Rectangle())
        }.buttonStyle(.plain)
            .contextMenu { Button(favorites.contains(station.appleBrowseID) ? "Remove favorite":"Add favorite") {favorite(station)} }
    }
    private var list:some View {
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(spacing:0) {
                    ForEach(visible,id:\.appleBrowseID) { item in
                        VStack(spacing:0) {station(item);Divider().padding(.horizontal,14)}.id(item.appleBrowseID)
                    }
                }
            }.task(id: loading) {
                if !loading, let channel { await Task.yield(); reader.scrollTo(channel.appleBrowseID,anchor:.center) }
            }
        }
    }
    private func browser(_ layout:LivePlayerLayout) -> some View {
        VStack(spacing:0) {
            toolbar
            Divider()
            if searching {ChannelBrowseSearchField(query:$query,prompt:"Search this group").padding(.horizontal,12)}
            if layout.rail == 0 {
                Menu {
                    ForEach(groups,id:\.self) { name in Button(groupName(name)) { choose(name) } }
                } label:{
                    HStack {Text(groupName(selected)).font(.subheadline.weight(.semibold)).lineLimit(1);Image(systemName:"chevron.down").font(.caption);Spacer()}
                        .frame(minHeight:44).padding(.horizontal,14)
                }.disabled(groups.isEmpty)
            }
            if loading && rows.isEmpty {ProgressView().frame(maxHeight:.infinity)}
            else if rows.isEmpty || failed {
                VStack {
                    Text(failed ? "Unable to load channels" : "No channels in this group").foregroundStyle(.secondary)
                    Button("Try again") {retry += 1}.foregroundStyle(AppleAccessTheme.accent).frame(minHeight:44)
                }.frame(maxHeight:.infinity)
            } else {
                ZStack {
                    list.opacity(grid ? 0:1).allowsHitTesting(!grid).accessibilityHidden(grid)
                    if hasGuide || grid {
                        ChannelsGuideView(wrapper:wrapper,isVisible:grid,playbackRows:visible,playingID:channel?.appleBrowseID,onWatch:tune)
                            .opacity(grid ? 1:0).allowsHitTesting(grid).accessibilityHidden(!grid)
                    }
                    if visible.isEmpty && !grid {Text("No matching channels").foregroundStyle(.secondary)}
                }
            }
        }.frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading)
    }
    private func info(_ compact:Bool) -> some View {
        VStack(alignment:.leading,spacing:6) {
            if let channel {
                Label(channel.name,systemImage:"speaker.wave.2.fill").font(.subheadline.bold()).lineLimit(1).foregroundStyle(AppleAccessTheme.accent)
                if engine.isLiveEdge {
                    AppleLiveListing(channel:channel,viewModel:wrapper.viewModel,extended:!compact).id(channel.appleBrowseID)
                } else {Text("Replay").font(.subheadline)}
            }
        }.padding(.horizontal,16)
    }
    var body: some View {
        GeometryReader { geo in
            let layout=LivePlayerLayout(size:geo.size,guide:grid)
            let video=layout.video
            let top=layout.side ? (layout.tablet ? 52.0:12.0) : video.maxY + 8
            HStack(spacing:0) {
                if layout.rail > 0 {groupRail.frame(width:layout.rail);Divider()}
                browser(layout)
            }.padding(.leading,layout.landscape ? 24:0)
                .padding(.trailing,layout.side ? geo.size.width - video.minX + 12:0)
                .padding(.top,top + (!layout.landscape ? 124:0)).padding(.bottom,18)
                .background(Color(red:0.043,green:0.051,blue:0.071).mask {
                    Canvas { context,size in
                        var path=Path(CGRect(origin:.zero,size:size));path.addRect(video)
                        context.fill(path,with:.color(.white),style:FillStyle(eoFill:true))
                    }
                })
            if layout.tablet && grid {
                info(false).frame(width:video.minX - 40,height:video.height,alignment:.leading).offset(x:22,y:video.minY)
            } else {
                info(layout.side && !layout.tablet).frame(width:layout.side ? video.width:geo.size.width,alignment:.leading)
                    .offset(x:layout.side ? video.minX:0,y:video.maxY + 12)
            }
            HStack {
                Button {engine.toggle()} label:{Image(systemName:engine.playing ? "pause.fill":"play.fill").frame(width:44,height:44)}
                    .accessibilityLabel(engine.playing ? "Pause":"Play")
                Spacer()
                Button(action:close) {Image(systemName:"arrow.up.left.and.arrow.down.right").frame(width:44,height:44)}
                    .accessibilityLabel("Full screen").accessibilityIdentifier("player.panel.done")
            }.padding(.horizontal,10).padding(.bottom,6)
                .frame(width:video.width,height:video.height,alignment:.bottom)
                .background(LinearGradient(colors:[.clear,.black.opacity(0.65)],startPoint:.center,endPoint:.bottom))
                .offset(x:video.minX,y:video.minY)
        }.buttonStyle(.plain).foregroundStyle(.white).tint(AppleAccessTheme.accent)
            .onAppear {hasGuide=grid}
            .task(id:scope) { await load() }
    }
}
