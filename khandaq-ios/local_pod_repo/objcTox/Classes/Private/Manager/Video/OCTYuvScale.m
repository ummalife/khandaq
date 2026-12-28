// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTYuvScale.h"

/// The first of the two columns (or rows) of a source of `from` that each of `to` reads, into `at`: the one round the
/// centre of its share, never past the last pair. NO for sizes it does not take.
static BOOL OCTYuvScaleStarts(NSInteger from, NSInteger to, int *at)
{
    if ((from < 2) || (to < 1) || (to > from)) {
        return NO;
    }
    for (NSInteger i = 0; i < to; i++) {
        const int64_t twice = (2 * (int64_t)i + 1) * (int64_t)from - (int64_t)to;
        const int64_t over = 2 * (int64_t)to;
        int64_t start = twice / over;
        if (((twice % over) != 0) && (twice < 0)) {
            start -= 1;
        }
        at[i] = (int)MAX((int64_t)0, MIN((int64_t)from - 2, start));
    }
    return YES;
}

/// One plane of `width` by `height` into `dst`, `dstRowBytes` a row, every pixel the mean of the two by two of the
/// source round its centre; the source's pixels lie `step` bytes apart.
static void OCTYuvScalePlane(const uint8_t *src,
                             size_t srcRowBytes,
                             NSInteger step,
                             uint8_t *dst,
                             NSInteger dstRowBytes,
                             const int *columns,
                             const int *rows,
                             NSInteger width,
                             NSInteger height)
{
    for (NSInteger y = 0; y < height; y++) {
        const uint8_t *top = src + (size_t)rows[y] * srcRowBytes;
        const uint8_t *bottom = top + srcRowBytes;
        uint8_t *out = dst + y * dstRowBytes;
        for (NSInteger x = 0; x < width; x++) {
            const NSInteger left = columns[x] * step;
            const NSInteger right = left + step;
            out[x] = (uint8_t)((top[left] + top[right] + bottom[left] + bottom[right] + 2) >> 2);
        }
    }
}

@interface OCTYuvScale ()
{
    NSInteger _fromWidth;
    NSInteger _fromHeight;
    NSInteger _toWidth;
    NSInteger _toHeight;
    int *_lumaColumns;
    int *_lumaRows;
    int *_chromaColumns;
    int *_chromaRows;
}
@end

@implementation OCTYuvScale

- (void)dealloc
{
    [self freeTables];
}

+ (NSArray<NSNumber *> *)startsFrom:(NSInteger)from to:(NSInteger)to
{
    if ((from < 2) || (to < 1) || (to > from)) {
        return nil;
    }
    int *at = malloc((size_t)to * sizeof(int));
    if (! at) {
        return nil;
    }
    NSMutableArray<NSNumber *> *starts = [NSMutableArray arrayWithCapacity:(NSUInteger)to];
    if (OCTYuvScaleStarts(from, to, at)) {
        for (NSInteger i = 0; i < to; i++) {
            [starts addObject:@(at[i])];
        }
    }
    free(at);
    return starts;
}

- (BOOL)scaleY:(const uint8_t *)y
       yRowBytes:(size_t)yRowBytes
            cbcr:(const uint8_t *)cbcr
    cbcrRowBytes:(size_t)cbcrRowBytes
       fromWidth:(NSInteger)fromWidth
      fromHeight:(NSInteger)fromHeight
            dstY:(uint8_t *)dstY
            dstU:(uint8_t *)dstU
            dstV:(uint8_t *)dstV
         toWidth:(NSInteger)toWidth
        toHeight:(NSInteger)toHeight
{
    const BOOL even = ((fromWidth % 2) == 0) && ((fromHeight % 2) == 0) && ((toWidth % 2) == 0) && ((toHeight % 2) == 0);
    if (! even || (fromWidth < 4) || (fromHeight < 4) || (toWidth < 2) || (toHeight < 2)
        || (toWidth > fromWidth) || (toHeight > fromHeight)
        || (yRowBytes < (size_t)fromWidth) || (cbcrRowBytes < (size_t)fromWidth)) {
        return NO;
    }
    if (! [self tablesFromWidth:fromWidth fromHeight:fromHeight toWidth:toWidth toHeight:toHeight]) {
        return NO;
    }

    const NSInteger chromaWidth = toWidth / 2;
    const NSInteger chromaHeight = toHeight / 2;
    OCTYuvScalePlane(y, yRowBytes, 1, dstY, toWidth, _lumaColumns, _lumaRows, toWidth, toHeight);
    // Cb and Cr lie woven: Cb at the even bytes of a row, Cr at the odd ones.
    OCTYuvScalePlane(cbcr, cbcrRowBytes, 2, dstU, chromaWidth, _chromaColumns, _chromaRows, chromaWidth, chromaHeight);
    OCTYuvScalePlane(cbcr + 1, cbcrRowBytes, 2, dstV, chromaWidth, _chromaColumns, _chromaRows, chromaWidth,
                     chromaHeight);
    return YES;
}

#pragma mark - Private

/// The columns and the rows each pixel reads for this pair of sizes, kept until another pair comes.
- (BOOL)tablesFromWidth:(NSInteger)fromWidth
             fromHeight:(NSInteger)fromHeight
                toWidth:(NSInteger)toWidth
               toHeight:(NSInteger)toHeight
{
    if (_lumaColumns && (fromWidth == _fromWidth) && (fromHeight == _fromHeight) && (toWidth == _toWidth)
        && (toHeight == _toHeight)) {
        return YES;
    }
    [self freeTables];
    _lumaColumns = malloc((size_t)toWidth * sizeof(int));
    _lumaRows = malloc((size_t)toHeight * sizeof(int));
    _chromaColumns = malloc((size_t)(toWidth / 2) * sizeof(int));
    _chromaRows = malloc((size_t)(toHeight / 2) * sizeof(int));
    if (! _lumaColumns || ! _lumaRows || ! _chromaColumns || ! _chromaRows
        || ! OCTYuvScaleStarts(fromWidth, toWidth, _lumaColumns)
        || ! OCTYuvScaleStarts(fromHeight, toHeight, _lumaRows)
        || ! OCTYuvScaleStarts(fromWidth / 2, toWidth / 2, _chromaColumns)
        || ! OCTYuvScaleStarts(fromHeight / 2, toHeight / 2, _chromaRows)) {
        [self freeTables];
        return NO;
    }
    _fromWidth = fromWidth;
    _fromHeight = fromHeight;
    _toWidth = toWidth;
    _toHeight = toHeight;
    return YES;
}

- (void)freeTables
{
    free(_lumaColumns);
    free(_lumaRows);
    free(_chromaColumns);
    free(_chromaRows);
    _lumaColumns = NULL;
    _lumaRows = NULL;
    _chromaColumns = NULL;
    _chromaRows = NULL;
}

@end
