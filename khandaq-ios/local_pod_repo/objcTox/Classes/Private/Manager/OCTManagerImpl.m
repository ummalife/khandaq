// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <objc/runtime.h>

#if TARGET_OS_IPHONE
#import <UIKit/UIKit.h>
#endif

#import "OCTManagerImpl.h"
#import "OCTTox.h"
#import "OCTToxEncryptSave.h"
#import "OCTManagerConfiguration.h"
#import "OCTManagerFactory.h"
#import "OCTSubmanagerBootstrapImpl.h"
#import "OCTSubmanagerCallsImpl.h"
#import "OCTSubmanagerChatsImpl.h"
#import "OCTSubmanagerFilesImpl.h"
#import "OCTSubmanagerFriendsImpl.h"
#import "OCTSubmanagerGroupsImpl.h"
#import "OCTSubmanagerObjectsImpl.h"
#import "OCTSubmanagerUserImpl.h"
#import "OCTRealmManager.h"
#import "OCTLogging.h"

/// KHANDAQ (task 48): how long a save of the Tox profile asked for by -managerSaveToxSoon waits for others.
static const NSTimeInterval kOCTToxSaveSoonWindow = 3.0;

@interface OCTManagerImpl () <OCTToxDelegate, OCTSubmanagerDataSource>

@property (copy, nonatomic, readonly) OCTManagerConfiguration *currentConfiguration;

@property (strong, nonatomic, readonly) OCTTox *tox;
@property (strong, nonatomic, readonly) NSObject *toxSaveFileLock;
/// KHANDAQ (task 48): a save asked for by -managerSaveToxSoon waits for its window. Under toxSaveFileLock.
@property (assign, nonatomic) BOOL toxSaveWaits;
/// The observers of the app leaving the screen, which save what waits.
@property (copy, nonatomic) NSArray<id<NSObject>> *toxSaveMomentObservers;

@property (strong, nonatomic, nonnull) OCTToxEncryptSave *encryptSave;

@property (strong, nonatomic, readonly) OCTRealmManager *realmManager;
@property (strong, atomic) NSNotificationCenter *notificationCenter;

@property (strong, nonatomic, readwrite) OCTSubmanagerBootstrapImpl *bootstrap;
@property (strong, nonatomic, readwrite) OCTSubmanagerCallsImpl *calls;
@property (strong, nonatomic, readwrite) OCTSubmanagerChatsImpl *chats;
@property (strong, nonatomic, readwrite) OCTSubmanagerFilesImpl *files;
@property (strong, nonatomic, readwrite) OCTSubmanagerFriendsImpl *friends;
@property (strong, nonatomic, readwrite) OCTSubmanagerGroupsImpl *groups;
@property (strong, nonatomic, readwrite) OCTSubmanagerObjectsImpl *objects;
@property (strong, nonatomic, readwrite) OCTSubmanagerUserImpl *user;

@end

@implementation OCTManagerImpl

#pragma mark -  Lifecycle

- (instancetype)initWithConfiguration:(OCTManagerConfiguration *)configuration
                                  tox:(OCTTox *)tox
                       toxEncryptSave:(OCTToxEncryptSave *)toxEncryptSave
                         realmManager:(OCTRealmManager *)realmManager
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _currentConfiguration = [configuration copy];

    _tox = tox;
    _tox.delegate = self;
    _toxSaveFileLock = [NSObject new];

    _encryptSave = toxEncryptSave;

    _realmManager = realmManager;
    _notificationCenter = [[NSNotificationCenter alloc] init];

    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): a proxy switched on that cannot be used holds the network.
    _tox.networkHeld = _currentConfiguration.networkHeld;
    [_tox start];
    [self saveTox];
    [self observeMomentsToSaveTox];

    [self createSubmanagers];

    return self;
}

- (void)dealloc
{
    for (id<NSObject> observer in _toxSaveMomentObservers) {
        [[NSNotificationCenter defaultCenter] removeObserver:observer];
    }

    // KHANDAQ (task 48): a save that waits goes before the core stops.
    if (_toxSaveWaits) {
        [self saveTox];
    }

    [self killSubmanagers];
    [self.tox stop];
}

#pragma mark -  Public

- (OCTManagerConfiguration *)configuration
{
    return [self.currentConfiguration copy];
}

- (NSData *)plainToxSaveData
{
    @synchronized(self.toxSaveFileLock) {
        return [self.tox save];
    }
}

- (NSString *)exportToxSaveFileAndReturnError:(NSError **)error
{
    @synchronized(self.toxSaveFileLock) {
        // KHANDAQ (task 48): the file exported holds what waited for its save.
        if (self.toxSaveWaits) {
            [self saveTox];
        }

        NSString *savedDataPath = self.currentConfiguration.fileStorage.pathForToxSaveFile;
        NSString *tempPath = self.currentConfiguration.fileStorage.pathForTemporaryFilesDirectory;
        tempPath = [tempPath stringByAppendingPathComponent:[savedDataPath lastPathComponent]];

        NSFileManager *fileManager = [NSFileManager defaultManager];

        if ([fileManager fileExistsAtPath:tempPath]) {
            [fileManager removeItemAtPath:tempPath error:error];
        }

        if (! [fileManager copyItemAtPath:savedDataPath toPath:tempPath error:error]) {
            return nil;
        }

        return tempPath;
    }
}

- (BOOL)changeEncryptPassword:(nonnull NSString *)newPassword oldPassword:(nonnull NSString *)oldPassword
{
    OCTToxEncryptSave *encryptSave = [self changeToxPassword:newPassword oldPassword:oldPassword];
    if (encryptSave == nil) {
        return NO;
    }

    if (! [self changeDatabasePassword:newPassword oldPassword:oldPassword]) {
        return NO;
    }

    self.encryptSave = encryptSave;
    [self saveTox];

    return YES;
}

- (BOOL)isManagerEncryptedWithPassword:(nonnull NSString *)password
{
    NSString *toxFilePath = self.currentConfiguration.fileStorage.pathForToxSaveFile;

    return [self isDataAtPath:toxFilePath encryptedWithPassword:password];
}

- (void)setIdleIterationAllowed:(BOOL)allowed
{
    self.tox.idleIterationAllowed = allowed;
}

- (void)holdToxcorePace
{
    [self.tox holdToxcorePace];
}

#pragma mark -  OCTSubmanagerDataSource

- (OCTTox *)managerGetTox
{
    return self.tox;
}

- (OCTManagerConfiguration *)managerGetConfiguration
{
    return self.currentConfiguration;
}

- (BOOL)managerIsToxConnected
{
    return (self.user.connectionStatus != OCTToxConnectionStatusNone);
}

- (void)managerSaveTox
{
    return [self saveTox];
}

- (void)managerSaveToxSoon
{
    @synchronized(self.toxSaveFileLock) {
        if (self.toxSaveWaits) {
            return;
        }
        self.toxSaveWaits = YES;
    }

    __weak typeof(self) weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kOCTToxSaveSoonWindow * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        [weakSelf saveToxIfItWaits];
    });
}

- (OCTRealmManager *)managerGetRealmManager
{
    return self.realmManager;
}

- (id<OCTFileStorageProtocol>)managerGetFileStorage
{
    return self.currentConfiguration.fileStorage;
}

- (NSNotificationCenter *)managerGetNotificationCenter
{
    return self.notificationCenter;
}

- (BOOL)managerUseFauxOfflineMessaging
{
    return self.currentConfiguration.useFauxOfflineMessaging;
}

- (id<OCTSubmanagerChats>)managerGetChats
{
    return self.chats;
}

- (id<OCTSubmanagerFriends>)managerGetFriends
{
    return self.friends;
}

- (id<OCTSubmanagerFiles>)managerGetFiles
{
    return self.files;
}

#pragma mark -  Private

- (NSData *)getSavedDataFromPath:(NSString *)path
{
    return [[NSFileManager defaultManager] fileExistsAtPath:path] ?
           ([NSData dataWithContentsOfFile:path]) :
           nil;
}

- (BOOL)isDataAtPath:(NSString *)path encryptedWithPassword:(NSString *)password
{
    NSData *savedData = [self getSavedDataFromPath:path];

    if (! savedData) {
        return NO;
    }

    if ([OCTToxEncryptSave isDataEncrypted:savedData]) {
        return [OCTToxEncryptSave decryptData:savedData withPassphrase:password error:nil] != nil;
    }

    return NO;
}

- (void)createSubmanagers
{
    // KHANDAQ (NET-04): the bootstrap knows whether toxcore has an IPv6 socket before its first pass can run (configure).
    OCTSubmanagerBootstrapImpl *bootstrap = [OCTSubmanagerBootstrapImpl new];
    bootstrap.ipv6Enabled = _currentConfiguration.options.ipv6Enabled;
    // Rule 7: through a proxy a pass hands toxcore IPv4 first.
    bootstrap.proxied = (_currentConfiguration.options.proxyType != OCTToxProxyTypeNone);
    bootstrap.networkHeld = _currentConfiguration.networkHeld;
    // KHANDAQ (task 45): the person's own nodes only: a pass takes the nodes the app adds, never those of nodes.json.
    bootstrap.ownNodesOnly = _currentConfiguration.ownNodesOnly;
    bootstrap.dataSource = self;
    [bootstrap configure];
    _bootstrap = bootstrap;
    _chats = [self createSubmanagerWithClass:[OCTSubmanagerChatsImpl class]];
    _files = [self createSubmanagerWithClass:[OCTSubmanagerFilesImpl class]];
    _friends = [self createSubmanagerWithClass:[OCTSubmanagerFriendsImpl class]];
    _groups = [self createSubmanagerWithClass:[OCTSubmanagerGroupsImpl class]];
    _objects = [self createSubmanagerWithClass:[OCTSubmanagerObjectsImpl class]];
    _user = [self createSubmanagerWithClass:[OCTSubmanagerUserImpl class]];

    OCTSubmanagerCallsImpl *calls = [[OCTSubmanagerCallsImpl alloc] initWithTox:_tox];
    calls.dataSource = self;
    _calls = calls;
    [_calls setupAndReturnError:nil];
}

- (void)killSubmanagers
{
    self.bootstrap = nil;
    self.calls = nil;
    self.chats = nil;
    self.files = nil;
    self.friends = nil;
    self.groups = nil;
    self.objects = nil;
    self.user = nil;
}

- (id)createSubmanagerWithClass:(Class)class
{
    id<OCTSubmanagerProtocol> submanager = [[class alloc] init];
    submanager.dataSource = self;

    if ([submanager respondsToSelector:@selector(configure)]) {
        [submanager configure];
    }

    return submanager;
}

- (BOOL)respondsToSelector:(SEL)aSelector
{
    id submanager = [self forwardingTargetForSelector:aSelector];

    if (submanager) {
        return YES;
    }

    return [super respondsToSelector:aSelector];
}

- (id)forwardingTargetForSelector:(SEL)aSelector
{
    struct objc_method_description description = protocol_getMethodDescription(@protocol(OCTToxDelegate), aSelector, NO, YES);

    if (description.name == NULL) {
        // We forward methods only from OCTToxDelegate protocol.
        return nil;
    }

    NSArray *submanagers = @[
        self.bootstrap,
        self.chats,
        self.files,
        self.friends,
        self.groups,
        self.objects,
        self.user,
    ];

    for (id delegate in submanagers) {
        if ([delegate respondsToSelector:aSelector]) {
            return delegate;
        }
    }

    return nil;
}

- (void)saveTox
{
    @synchronized(self.toxSaveFileLock) {
        // KHANDAQ (task 48): a save that waited goes with this one.
        self.toxSaveWaits = NO;

        NSData *data = [self.tox save];
        NSError *error = nil;

        data = [self.encryptSave encryptData:data error:&error];

        if (! data) {
            OCTLogError(@"saveTox encrypt failed: %@", error);
            return;
        }

        if (! [data writeToFile:self.currentConfiguration.fileStorage.pathForToxSaveFile options:NSDataWritingAtomic error:&error]) {
            OCTLogError(@"saveTox write failed: %@", error);
        }
    }
}

/// KHANDAQ (task 48): the save that waited for its window, unless a save took it meanwhile.
- (void)saveToxIfItWaits
{
    @synchronized(self.toxSaveFileLock) {
        if (self.toxSaveWaits) {
            [self saveTox];
        }
    }
}

/// KHANDAQ (task 48): the app leaving the screen, going to the background or ending saves what waits at once: the
/// system may suspend it before the window ends.
- (void)observeMomentsToSaveTox
{
#if TARGET_OS_IPHONE
    __weak typeof(self) weakSelf = self;
    NSMutableArray<id<NSObject>> *observers = [NSMutableArray array];

    for (NSNotificationName name in @[UIApplicationWillResignActiveNotification,
                                      UIApplicationDidEnterBackgroundNotification,
                                      UIApplicationWillTerminateNotification]) {
        // No queue: on the thread that posts, the main one, before the notification returns.
        [observers addObject:[[NSNotificationCenter defaultCenter] addObserverForName:name
                                                                               object:nil
                                                                                queue:nil
                                                                           usingBlock:^(NSNotification *notification) {
            [weakSelf saveToxThatWaitsAsTheAppLeaves];
        }]];
    }

    self.toxSaveMomentObservers = observers;
#endif
}

#if TARGET_OS_IPHONE
- (void)saveToxThatWaitsAsTheAppLeaves
{
    @synchronized(self.toxSaveFileLock) {
        if (! self.toxSaveWaits) {
            return;
        }
    }

    UIApplication *application = [UIApplication sharedApplication];
    __block UIBackgroundTaskIdentifier task = UIBackgroundTaskInvalid;
    task = [application beginBackgroundTaskWithName:@"OCTManager Tox save" expirationHandler:^{
        if (task != UIBackgroundTaskInvalid) {
            [application endBackgroundTask:task];
            task = UIBackgroundTaskInvalid;
        }
    }];

    [self saveToxIfItWaits];

    if (task != UIBackgroundTaskInvalid) {
        [application endBackgroundTask:task];
        task = UIBackgroundTaskInvalid;
    }
}
#endif

// On success returns encryptSave with new password.
- (OCTToxEncryptSave *)changeToxPassword:(NSString *)newPassword oldPassword:(NSString *)oldPassword
{
    NSString *toxFilePath = self.currentConfiguration.fileStorage.pathForToxSaveFile;

    if (! [self isDataAtPath:toxFilePath encryptedWithPassword:oldPassword]) {
        return nil;
    }

    __block OCTToxEncryptSave *newEncryptSave;

    @synchronized(self.toxSaveFileLock) {
        // Passing nil as tox data as we are setting new password.
        newEncryptSave = [[OCTToxEncryptSave alloc] initWithPassphrase:newPassword toxData:nil error:nil];
    }

    return newEncryptSave;
}

- (BOOL)changeDatabasePassword:(NSString *)newPassword oldPassword:(NSString *)oldPassword
{
    NSParameterAssert(newPassword);
    NSParameterAssert(oldPassword);

    NSString *encryptedKeyPath = self.currentConfiguration.fileStorage.pathForDatabaseEncryptionKey;
    NSData *encryptedKey = [NSData dataWithContentsOfFile:encryptedKeyPath];

    if (! encryptedKey) {
        return NO;
    }

    NSData *key = [OCTToxEncryptSave decryptData:encryptedKey withPassphrase:oldPassword error:nil];

    if (! key) {
        return NO;
    }

    NSData *newEncryptedKey = [OCTToxEncryptSave encryptData:key withPassphrase:newPassword error:nil];

    if (! newEncryptedKey) {
        return NO;
    }

    return [newEncryptedKey writeToFile:encryptedKeyPath options:NSDataWritingAtomic error:nil];
}

@end
