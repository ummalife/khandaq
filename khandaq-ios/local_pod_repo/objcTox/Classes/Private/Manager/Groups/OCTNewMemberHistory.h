// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (inbox #137): the history a new member of a group gets when its founder allows it, the one rule of every
 * Khandaq client (docs/DESIGN-history-new-members.md; its cases, tools/history/new_member_history_vectors.json, are run
 * by NewMemberHistoryVectorTests). The counterpart of Android's NewMemberHistory, side by side with it.
 *
 * Pure: the packets of section 4 and the choices of sections 1 to 3 and 5. What toxcore, the profile and the battery
 * say comes in from OCTNewMemberHistoryServer and OCTNewMemberHistoryClient. Only Foundation is imported here, so the
 * tests take this header as it is.
 */

typedef NS_ENUM(NSInteger, OCTNewMemberHistorySetting) {
    /// No value heard from the founder (rule 3): it serves nothing, as for Hidden.
    OCTNewMemberHistorySettingUnknown = -1,
    OCTNewMemberHistorySettingHidden = 0,
    OCTNewMemberHistorySettingVisible = 1,
};

/// The verdict of `02 61` (rule 17); the raw values are the wire's.
typedef NS_ENUM(NSInteger, OCTNewMemberHistoryVerdict) {
    OCTNewMemberHistoryVerdictServing = 0,
    OCTNewMemberHistoryVerdictHidden = 1,
    OCTNewMemberHistoryVerdictUnknown = 2,
    OCTNewMemberHistoryVerdictBusy = 3,
    OCTNewMemberHistoryVerdictNothing = 4,
};

/// How a serve ended (rules 18, 19, 25): the first two are the wire's `02 65` status; a cut never goes on the wire.
typedef NS_ENUM(NSInteger, OCTNewMemberHistoryStatus) {
    OCTNewMemberHistoryStatusComplete = 0,
    OCTNewMemberHistoryStatusStopped = 1,
    OCTNewMemberHistoryStatusCut = 2,
};

/// What a history row from a peer does against the session of its group (rule 27).
typedef NS_ENUM(NSInteger, OCTNewMemberHistoryAccept) {
    /// No open session from that peer: today's rules (the 200 minutes).
    OCTNewMemberHistoryAcceptToday = 0,
    /// In the window of the open session: taken whatever its age.
    OCTNewMemberHistoryAcceptSession = 1,
    /// From the server of the session, out of its window: dropped.
    OCTNewMemberHistoryAcceptDrop = 2,
};

/// How a row goes in a serve (rule 9).
typedef NS_ENUM(NSInteger, OCTNewMemberHistoryForm) {
    /// Not served (rule 9: no video, no file over 36,701 bytes that is neither a voice note nor a picture).
    OCTNewMemberHistoryFormSkip = -1,
    OCTNewMemberHistoryFormText = 0,
    OCTNewMemberHistoryFormWhole = 1,
    OCTNewMemberHistoryFormVoice = 2,
    OCTNewMemberHistoryFormPreview = 3,
};

extern const uint8_t kOCTNewMemberHistoryPacketRequest;
extern const uint8_t kOCTNewMemberHistoryPacketAnswer;
extern const uint8_t kOCTNewMemberHistoryPacketPreview;
extern const uint8_t kOCTNewMemberHistoryPacketVoice;
extern const uint8_t kOCTNewMemberHistoryPacketPart;
extern const uint8_t kOCTNewMemberHistoryPacketEnd;
extern const uint8_t kOCTNewMemberHistoryPacketSetting;

extern const NSUInteger kOCTNewMemberHistoryRequestSize;
extern const NSUInteger kOCTNewMemberHistoryAnswerSize;
extern const NSUInteger kOCTNewMemberHistoryPreviewHeader;
extern const NSUInteger kOCTNewMemberHistoryVoiceSize;
extern const NSUInteger kOCTNewMemberHistoryPartHeader;
extern const NSUInteger kOCTNewMemberHistoryEndSize;
extern const NSUInteger kOCTNewMemberHistorySettingSize;

/// 604,800 s: the 7 days a new member gets (rule 9).
extern const uint64_t kOCTNewMemberHistoryWindowSeconds;
/// 500 rows a serve at most.
extern const NSInteger kOCTNewMemberHistoryMostRows;
/// 8 MiB a serve at most (rule 11).
extern const uint64_t kOCTNewMemberHistoryServeBytes;
extern const uint64_t kOCTNewMemberHistoryWholeFileMax;
extern const uint64_t kOCTNewMemberHistoryPreviewMax;
extern const NSInteger kOCTNewMemberHistoryPreviewSideMax;
extern const uint64_t kOCTNewMemberHistoryVoiceMax;
extern const NSUInteger kOCTNewMemberHistoryChunkPayload;
extern const uint64_t kOCTNewMemberHistoryClockSlackSeconds;
extern const NSTimeInterval kOCTNewMemberHistoryAnswerWait;
extern const NSTimeInterval kOCTNewMemberHistoryStall;
extern const NSInteger kOCTNewMemberHistoryServesPerAttempt;
extern const NSInteger kOCTNewMemberHistoryProbesPerAttempt;
extern const NSTimeInterval kOCTNewMemberHistoryAttemptLifetime;
extern const NSInteger kOCTNewMemberHistoryServesPerHour;
extern const NSInteger kOCTNewMemberHistoryServesPerDay;
extern const NSInteger kOCTNewMemberHistoryBatteryMinPercent;
extern NSString *const kOCTNewMemberHistoryVoiceSuffix;
/// Khandaq Community's chat id, upper case: the same as the app's KhandaqCommunity.chatIdHex, which a test holds it to.
extern NSString *const kOCTNewMemberHistoryCommunityChatIdHex;

#pragma mark - Packets

/// `02 60`: what a new member asks for.
@interface OCTNewMemberHistoryRequest : NSObject
@property (nonatomic, assign, readonly) uint32_t session;
@property (nonatomic, assign, readonly) uint64_t since;
@property (nonatomic, assign, readonly) uint64_t until;
/// 1 to 500: a larger number is taken as 500.
@property (nonatomic, assign, readonly) NSInteger most;
@property (nonatomic, assign, readonly) NSInteger flags;
- (instancetype)initWithSession:(uint32_t)session
                          since:(uint64_t)since
                          until:(uint64_t)until
                           most:(NSInteger)most
                          flags:(NSInteger)flags NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// `02 61`: the verdict of a member asked.
@interface OCTNewMemberHistoryAnswer : NSObject
@property (nonatomic, assign, readonly) uint32_t session;
@property (nonatomic, assign, readonly) OCTNewMemberHistoryVerdict verdict;
@property (nonatomic, assign, readonly) uint64_t coverFrom;
@property (nonatomic, assign, readonly) NSInteger rows;
@property (nonatomic, assign, readonly) uint64_t bytes;
- (instancetype)initWithSession:(uint32_t)session
                        verdict:(OCTNewMemberHistoryVerdict)verdict
                      coverFrom:(uint64_t)coverFrom
                           rows:(NSInteger)rows
                          bytes:(uint64_t)bytes NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// What `02 62` and `02 63` share: whose file it was, when, and its name.
@interface OCTNewMemberHistoryFileRow : NSObject
@property (nonatomic, assign, readonly) uint32_t session;
/// 32 bytes.
@property (nonatomic, copy, readonly) NSData *msgId;
/// The author's key in the group, 64 hex digits in upper case.
@property (nonatomic, copy, readonly) NSString *author;
@property (nonatomic, assign, readonly) uint64_t ts;
@property (nonatomic, copy, readonly) NSString *name;
@property (nonatomic, copy, readonly) NSString *filename;
- (instancetype)init NS_UNAVAILABLE;
@end

/// `02 62`: the preview of a picture; `size` is the picture's.
@interface OCTNewMemberHistoryPreview : OCTNewMemberHistoryFileRow
@property (nonatomic, assign, readonly) uint64_t size;
@property (nonatomic, assign, readonly) NSInteger width;
@property (nonatomic, assign, readonly) NSInteger height;
@property (nonatomic, copy, readonly) NSData *jpeg;
- (instancetype)initWithSession:(uint32_t)session
                          msgId:(NSData *)msgId
                         author:(NSString *)author
                             ts:(uint64_t)ts
                           name:(NSString *)name
                       filename:(NSString *)filename
                           size:(uint64_t)size
                          width:(NSInteger)width
                         height:(NSInteger)height
                           jpeg:(NSData *)jpeg;
@end

/// `02 63`: a voice note whose parts follow.
@interface OCTNewMemberHistoryVoice : OCTNewMemberHistoryFileRow
@property (nonatomic, assign, readonly) uint32_t size;
@property (nonatomic, assign, readonly) NSInteger chunks;
@property (nonatomic, copy, readonly) NSData *sha256;
- (instancetype)initWithSession:(uint32_t)session
                          msgId:(NSData *)msgId
                         author:(NSString *)author
                             ts:(uint64_t)ts
                           name:(NSString *)name
                       filename:(NSString *)filename
                           size:(uint32_t)size
                         chunks:(NSInteger)chunks
                         sha256:(NSData *)sha256;
@end

/// `02 64`: a part of a voice note.
@interface OCTNewMemberHistoryPart : NSObject
@property (nonatomic, assign, readonly) uint32_t session;
@property (nonatomic, copy, readonly) NSData *msgId;
@property (nonatomic, assign, readonly) NSInteger index;
@property (nonatomic, copy, readonly) NSData *payload;
- (instancetype)init NS_UNAVAILABLE;
@end

/// `02 65`: the end of a serve.
@interface OCTNewMemberHistoryEnd : NSObject
@property (nonatomic, assign, readonly) uint32_t session;
@property (nonatomic, assign, readonly) OCTNewMemberHistoryStatus status;
@property (nonatomic, assign, readonly) NSInteger rows;
@property (nonatomic, assign, readonly) uint64_t newest;
- (instancetype)init NS_UNAVAILABLE;
@end

#pragma mark - The choices

/// A peer of the group as the new member sees it (rule 15).
@interface OCTNewMemberHistoryPeer : NSObject
@property (nonatomic, copy, readonly) NSString *key;
@property (nonatomic, assign, readonly) BOOL observer;
@property (nonatomic, assign, readonly) BOOL online;
@property (nonatomic, assign, readonly) BOOL own;
- (instancetype)initWithKey:(NSString *)key observer:(BOOL)observer online:(BOOL)online own:(BOOL)own NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// A row a server holds, as the rules need it.
@interface OCTNewMemberHistoryRow : NSObject
@property (nonatomic, assign, readonly) uint64_t ts;
@property (nonatomic, assign, readonly) BOOL text;
/// The UTF-8 bytes of a text, or the size of a file.
@property (nonatomic, assign, readonly) uint64_t bytes;
@property (nonatomic, copy, readonly) NSString *filename;
/// The bytes of the preview the server can make of a picture, or -1 when it cannot.
@property (nonatomic, assign, readonly) int64_t preview;
@property (nonatomic, assign, readonly) BOOL firstHand;
@property (nonatomic, assign, readonly) BOOL privateRow;
@property (nonatomic, assign, readonly) BOOL deleted;
@property (nonatomic, assign, readonly) BOOL pending;
@property (nonatomic, assign, readonly) BOOL hasAuthor;
/// Whatever the caller needs back.
@property (nonatomic, strong, readonly, nullable) id tag;
- (instancetype)initWithTs:(uint64_t)ts
                      text:(BOOL)text
                     bytes:(uint64_t)bytes
                  filename:(nullable NSString *)filename
                   preview:(int64_t)preview
                 firstHand:(BOOL)firstHand
                privateRow:(BOOL)privateRow
                   deleted:(BOOL)deleted
                   pending:(BOOL)pending
                 hasAuthor:(BOOL)hasAuthor
                       tag:(nullable id)tag NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// A row picked for a serve, and how it goes.
@interface OCTNewMemberHistoryPick : NSObject
@property (nonatomic, strong, readonly) OCTNewMemberHistoryRow *row;
@property (nonatomic, assign, readonly) OCTNewMemberHistoryForm form;
@property (nonatomic, assign, readonly) uint64_t bytes;
- (instancetype)init NS_UNAVAILABLE;
@end

/// What a serve sends, oldest first, and its bytes.
@interface OCTNewMemberHistorySelection : NSObject
@property (nonatomic, copy, readonly) NSArray<OCTNewMemberHistoryPick *> *send;
@property (nonatomic, assign, readonly) uint64_t bytes;
- (instancetype)init NS_UNAVAILABLE;
@end

/// What a member knows of itself when it is asked (rule 22).
@interface OCTNewMemberHistoryServerState : NSObject
@property (nonatomic, assign) OCTNewMemberHistorySetting setting;
@property (nonatomic, assign) BOOL servingNow;
@property (nonatomic, assign) NSInteger lastHour;
@property (nonatomic, assign) NSInteger lastDay;
@property (nonatomic, assign) BOOL servedAskerToday;
@property (nonatomic, assign) BOOL phone;
@property (nonatomic, assign) BOOL charging;
@property (nonatomic, assign) NSInteger battery;
@property (nonatomic, assign) BOOL saver;
@property (nonatomic, assign) NSInteger rowsInWindow;
@end

/**
 * KHANDAQ (inbox #137): an open session of a new member (rules 18, 19, 27, 30): its server, the start of its window, and
 * what this device stored from it. Thread-safe: the rows of the history are stored on the main thread, the session is
 * kept there as well, and the counts are read when it ends.
 */
@interface OCTNewMemberHistorySession : NSObject
/// The server's key, upper case.
@property (nonatomic, copy, readonly) NSString *serverKey;
@property (nonatomic, assign, readonly) uint64_t since;
@property (atomic, assign, readonly) NSInteger got;
@property (atomic, assign, readonly) uint64_t bytes;
@property (atomic, assign, readonly) uint64_t newest;
- (instancetype)initWithServerKey:(NSString *)serverKey since:(uint64_t)since NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
/// Whether a row from `peerKey` (any case) taken at `ts` falls in the window, out of it, or is not the session's.
- (OCTNewMemberHistoryAccept)acceptFromPeerKey:(nullable NSString *)peerKey timestamp:(uint64_t)ts now:(uint64_t)now NS_SWIFT_NAME(accept(peerKey:timestamp:now:));
/// Whether one more row of `bytes` stays within the session's 500 rows and 8 MiB (rule 30).
- (BOOL)fitsBytes:(uint64_t)bytes NS_SWIFT_NAME(fits(bytes:));
/// A row of the session was stored.
- (void)storedTimestamp:(uint64_t)ts bytes:(uint64_t)bytes NS_SWIFT_NAME(stored(timestamp:bytes:));
/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): whether the session takes one more record of a
/// file (02 53) from its server: NO past the 64 a serve carries. A record is no row of the session (its rule 11): it
/// counts toward neither its rows nor its bytes.
- (BOOL)takesRecord;
@end

@interface OCTNewMemberHistory : NSObject

- (instancetype)init NS_UNAVAILABLE;

#pragma mark Building

+ (NSData *)requestPacketWithSession:(uint32_t)session
                               since:(uint64_t)since
                               until:(uint64_t)until
                                most:(NSInteger)most
                               flags:(NSInteger)flags NS_SWIFT_NAME(requestPacket(session:since:until:most:flags:));
+ (NSData *)answerPacketWithSession:(uint32_t)session
                            verdict:(OCTNewMemberHistoryVerdict)verdict
                          coverFrom:(uint64_t)coverFrom
                               rows:(NSInteger)rows
                              bytes:(uint64_t)bytes NS_SWIFT_NAME(answerPacket(session:verdict:coverFrom:rows:bytes:));
+ (NSData *)previewPacket:(OCTNewMemberHistoryPreview *)preview NS_SWIFT_NAME(previewPacket(_:));
+ (NSData *)voicePacket:(OCTNewMemberHistoryVoice *)voice NS_SWIFT_NAME(voicePacket(_:));
/// The part `index` of a voice note: `length` bytes of `bytes` from `offset`.
+ (NSData *)partPacketWithSession:(uint32_t)session
                            msgId:(NSData *)msgId
                            index:(NSInteger)index
                            bytes:(NSData *)bytes
                           offset:(NSUInteger)offset
                           length:(NSUInteger)length NS_SWIFT_NAME(partPacket(session:msgId:index:bytes:offset:length:));
+ (NSData *)endPacketWithSession:(uint32_t)session
                          status:(OCTNewMemberHistoryStatus)status
                            rows:(NSInteger)rows
                          newest:(uint64_t)newest NS_SWIFT_NAME(endPacket(session:status:rows:newest:));
+ (NSData *)settingPacketVisible:(BOOL)visible NS_SWIFT_NAME(settingPacket(visible:));

#pragma mark Reading (rules 25 and 26): nil when a receiver drops the packet

/// Whether `data` starts with the magic, version 2 and that packet id.
+ (BOOL)isPacket:(nullable NSData *)data withId:(uint8_t)packetId NS_SWIFT_NAME(isPacket(_:id:));
/// Whether `data` is a packet of this contract, `02 60` to `02 66`.
+ (BOOL)isNewMemberHistoryPacket:(nullable NSData *)data NS_SWIFT_NAME(isNewMemberHistoryPacket(_:));

+ (nullable OCTNewMemberHistoryRequest *)readRequest:(nullable NSData *)data NS_SWIFT_NAME(readRequest(_:));
+ (nullable OCTNewMemberHistoryAnswer *)readAnswer:(nullable NSData *)data NS_SWIFT_NAME(readAnswer(_:));
+ (nullable OCTNewMemberHistoryPreview *)readPreview:(nullable NSData *)data NS_SWIFT_NAME(readPreview(_:));
+ (nullable OCTNewMemberHistoryVoice *)readVoice:(nullable NSData *)data NS_SWIFT_NAME(readVoice(_:));
+ (nullable OCTNewMemberHistoryPart *)readPart:(nullable NSData *)data NS_SWIFT_NAME(readPart(_:));
+ (nullable OCTNewMemberHistoryEnd *)readEnd:(nullable NSData *)data NS_SWIFT_NAME(readEnd(_:));
/// The value of a `02 66`, or Unknown when it is dropped.
+ (OCTNewMemberHistorySetting)readSetting:(nullable NSData *)data NS_SWIFT_NAME(readSetting(_:));

+ (NSInteger)chunksOfSize:(uint64_t)size NS_SWIFT_NAME(chunks(size:));
+ (BOOL)isPhoto:(nullable NSString *)filename NS_SWIFT_NAME(isPhoto(_:));
+ (BOOL)isVoiceNote:(nullable NSString *)filename NS_SWIFT_NAME(isVoiceNote(_:));

#pragma mark The setting (section 1)

/// Whether the group is Khandaq Community, whose setting is Visible whatever any packet says (rule 4).
+ (BOOL)isCommunityChatId:(nullable NSString *)chatIdHex NS_SWIFT_NAME(isCommunity(chatId:));

/// What a member holds after a `02 66` from a peer that is, or is not, the founder (rules 4 and 6).
+ (OCTNewMemberHistorySetting)settingAfterChatId:(nullable NSString *)chatIdHex
                                     fromFounder:(BOOL)fromFounder
                                            data:(nullable NSData *)data
                                            held:(OCTNewMemberHistorySetting)held NS_SWIFT_NAME(settingAfter(chatId:fromFounder:data:held:));

#pragma mark The candidates (rule 15)

/// The keys to ask, in order, upper case: online, not ours, not observers, not asked yet; the lowest key first.
+ (NSArray<NSString *> *)candidatesOfPeers:(NSArray<OCTNewMemberHistoryPeer *> *)peers
                                     asked:(NSArray<NSString *> *)asked NS_SWIFT_NAME(candidates(peers:asked:));

#pragma mark What a server sends (rules 9 to 12)

+ (OCTNewMemberHistoryForm)formOfRow:(OCTNewMemberHistoryRow *)row NS_SWIFT_NAME(form(row:));

/// The rows of a serve: the newest `most` of the window, walked from the newest while they fit in 8 MiB (a file that
/// does not is left out, a text that does not ends the walk), oldest first. `rows` come in the order they were stored.
+ (OCTNewMemberHistorySelection *)selectRows:(NSArray<OCTNewMemberHistoryRow *> *)rows
                                       since:(uint64_t)since
                                       until:(uint64_t)until
                                        most:(NSInteger)most
                                         now:(uint64_t)now NS_SWIFT_NAME(select(rows:since:until:most:now:));

#pragma mark The verdict (rules 17 and 22)

+ (OCTNewMemberHistoryVerdict)verdictOfState:(OCTNewMemberHistoryServerState *)state NS_SWIFT_NAME(verdict(state:));

#pragma mark The new member's side (rules 19 and 27)

+ (OCTNewMemberHistoryAccept)acceptWithSessionOpen:(BOOL)sessionOpen
                                        fromServer:(BOOL)fromServer
                                             since:(uint64_t)since
                                               now:(uint64_t)now
                                         timestamp:(uint64_t)ts NS_SWIFT_NAME(accept(sessionOpen:fromServer:since:now:timestamp:));

/// What the new member asks the next candidate after a serve, or nil when the attempt is done (rule 19).
+ (nullable OCTNewMemberHistoryRequest *)nextAfterRequest:(OCTNewMemberHistoryRequest *)request
                                                   status:(OCTNewMemberHistoryStatus)status
                                                      got:(NSInteger)got
                                                   newest:(uint64_t)newest
                                               answerRows:(NSInteger)answerRows
                                                coverFrom:(uint64_t)coverFrom
                                               servesDone:(NSInteger)servesDone
                                               probesDone:(NSInteger)probesDone NS_SWIFT_NAME(next(after:status:got:newest:answerRows:coverFrom:servesDone:probesDone:));

/// Upper-case hex of `data`.
+ (NSString *)upperHexOfData:(nullable NSData *)data NS_SWIFT_NAME(upperHex(_:));
/// The bytes of a hex string, nil for anything that is not whole hex.
+ (nullable NSData *)dataOfHex:(nullable NSString *)hex NS_SWIFT_NAME(data(hex:));

@end

NS_ASSUME_NONNULL_END
