#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN
/// Metadata parsing only. No player, drawable, audio session or decoder is created.
@interface AppleMediaProbe : NSObject
- (instancetype)initWithURL:(NSURL *)url timeout:(int)milliseconds NS_SWIFT_NAME(init(url:timeout:));
- (BOOL)start;
- (void)cancel;
/// 0 pending, 1 complete with container tracks, 2 unavailable/failed.
@property (atomic, readonly) NSInteger result;
@property (atomic, readonly, copy) NSArray<NSString *> *audioLanguages;
@property (atomic, readonly, copy) NSArray<NSString *> *subtitleLanguages;
@end
NS_ASSUME_NONNULL_END
