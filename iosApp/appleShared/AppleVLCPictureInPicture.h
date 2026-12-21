#import <TargetConditionals.h>

#if TARGET_OS_IOS
#import <UIKit/UIKit.h>

@class VLCMediaPlayer;

NS_ASSUME_NONNULL_BEGIN

@interface AppleVLCPictureInPicture : NSObject
- (instancetype)initWithSurface:(UIView *)surface player:(VLCMediaPlayer *)player NS_SWIFT_NAME(init(surface:player:));
- (void)updatePlaybackState;
- (void)endPictureInPicture NS_SWIFT_NAME(endPictureInPicture());
@end

NS_ASSUME_NONNULL_END
#endif
