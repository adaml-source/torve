#import "AppleVLCPictureInPicture.h"

#if TARGET_OS_IOS
@import VLCKit;

@interface AppleVLCPictureInPicture () <VLCDrawable, VLCPictureInPictureDrawable, VLCPictureInPictureMediaControlling>
@property (nonatomic, weak) UIView *surface;
@property (nonatomic, weak) VLCMediaPlayer *player;
@property (nonatomic, weak) id<VLCPictureInPictureWindowControlling> pictureInPictureWindow;
@end

@implementation AppleVLCPictureInPicture {
    BOOL _ended;
    BOOL _lastPlaying;
    BOOL _lastSeekable;
    int64_t _lastDuration;
}

- (instancetype)initWithSurface:(UIView *)surface player:(VLCMediaPlayer *)player {
    self = [super init];
    if (self) {
        _surface = surface;
        _player = player;
    }
    return self;
}

- (void)addSubview:(UIView *)view {
    [self.surface addSubview:view];
}

- (CGRect)bounds {
    return self.surface.bounds;
}

- (id<VLCPictureInPictureMediaControlling>)mediaController {
    return self;
}

- (void (^)(id<VLCPictureInPictureWindowControlling>))pictureInPictureReady {
    __weak typeof(self) weakSelf = self;
    return ^(id<VLCPictureInPictureWindowControlling> controller) {
        dispatch_async(dispatch_get_main_queue(), ^{
            AppleVLCPictureInPicture *drawable = weakSelf;
            if (!drawable || drawable->_ended) return;
            drawable.pictureInPictureWindow = controller;
            [controller invalidatePlaybackState];
        });
    };
}

- (void)updatePlaybackState {
    id<VLCPictureInPictureWindowControlling> controller = self.pictureInPictureWindow;
    if (!controller) return;

    BOOL playing = self.isMediaPlaying;
    BOOL seekable = self.isMediaSeekable;
    int64_t duration = self.mediaLength;
    if (playing == _lastPlaying && seekable == _lastSeekable && duration == _lastDuration) return;

    _lastPlaying = playing;
    _lastSeekable = seekable;
    _lastDuration = duration;
    [controller invalidatePlaybackState];
}

- (void)endPictureInPicture {
    _ended = YES;
    // Teardown can race a late renderer attachment or a system playback
    // command. Disconnect both destinations before the next channel starts.
    self.surface = nil;
    self.player = nil;
    [self.pictureInPictureWindow stopPictureInPicture];
    self.pictureInPictureWindow = nil;
}

- (void)play {
    [self.player play];
}

- (void)pause {
    [self.player pause];
}

- (int64_t)mediaLength {
    return MAX(0, self.player.media.length.intValue);
}

- (int64_t)mediaTime {
    return MAX(0, self.player.time.intValue);
}

- (BOOL)isMediaSeekable {
    return self.player.isSeekable && self.mediaLength > 0;
}

- (BOOL)isMediaPlaying {
    return self.player.isPlaying;
}

- (void)seekBy:(int64_t)offset completion:(dispatch_block_t)completion {
    // VLCKit takes a 32-bit relative offset in milliseconds.
    int64_t time = self.mediaTime;
    int64_t boundedOffset = MAX(-time, MIN(offset, self.mediaLength - time));
    if (!self.isMediaSeekable || boundedOffset == 0 ||
        ![self.player jumpWithOffset:(int)boundedOffset completion:completion]) {
        completion();
    }
}

@end
#endif
