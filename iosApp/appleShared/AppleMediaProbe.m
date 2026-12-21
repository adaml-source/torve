#import "AppleMediaProbe.h"
@import VLCKit;

@interface AppleMediaProbe () <VLCMediaParserDelegate>
@property (nonatomic, strong) VLCLibrary *library;
@property (nonatomic, strong) VLCMediaParser *parser;
@property (nonatomic, strong) VLCMedia *media;
@property (atomic, readwrite) NSInteger result;
@property (atomic, readwrite, copy) NSArray<NSString *> *audioLanguages;
@property (atomic, readwrite, copy) NSArray<NSString *> *subtitleLanguages;
@end

@implementation AppleMediaProbe
- (instancetype)initWithURL:(NSURL *)url timeout:(int)milliseconds {
    self = [super init];
    if (self) {
        // An isolated quiet library also keeps signed URLs out of player debug logs.
        // The pinned VLCKit passes its documented millisecond timeout straight to
        // libvlc 4's microsecond field. Inherit the library option instead: that
        // option explicitly uses milliseconds and libvlc performs the conversion.
        NSString *timeoutOption = [NSString stringWithFormat:@"--preparse-timeout=%d", MAX(1, milliseconds)];
        _library = [[VLCLibrary alloc] initWithOptions:@[@"--quiet", timeoutOption]];
        _parser = [[VLCMediaParser alloc] initWithLibrary:_library timeout:-1];
        _parser.delegate = self;
        _media = [[VLCMedia alloc] initWithURL:url];
        _audioLanguages = @[];
        _subtitleLanguages = @[];
    }
    return self;
}
- (BOOL)start {
    if ([_parser queueMedia:_media options:VLCMediaParse] == 0) return YES;
    self.result = 2;
    return NO;
}
- (void)mediaFinishedParsing:(VLCMedia *)media withStatus:(VLCMediaParsedStatus)status {
#if DEBUG
    // Only status/counts: never log a provider URL, credential or filename.
    NSLog(@"Source track inspection status=%ld tracks=%lu", (long)status, (unsigned long)media.tracksInformation.count);
#endif
    if (status != VLCMediaParsedStatusDone || media.tracksInformation.count == 0) {
        self.result = 2;
        return;
    }
    NSMutableArray<NSString *> *audio = [NSMutableArray array];
    NSMutableArray<NSString *> *subtitles = [NSMutableArray array];
    for (VLCMediaTrack *track in media.tracksInformation) {
        NSString *language = track.language.length ? track.language : track.trackDescription;
        if (!language.length) continue;
        if (track.type == VLCMediaTrackTypeAudio) [audio addObject:language];
        else if (track.type == VLCMediaTrackTypeText) [subtitles addObject:language];
    }
    self.audioLanguages = audio;
    self.subtitleLanguages = subtitles;
    self.result = 1;
}
- (void)cancel { [_parser cancelParsingForMedia:_media]; }
- (void)dealloc { _parser.delegate = nil; [_parser cancelAllParsing]; }
@end
