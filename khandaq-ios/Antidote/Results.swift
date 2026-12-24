// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// Swift wrapper for RLMResults
class Results<T: OCTObject> {
    fileprivate let results: RLMResults<AnyObject>

    var count: Int {
        get {
            return Int(results.count)
        }
    }

    var firstObject: T {
        get {
            return results.firstObject() as! T
        }
    }

    var lastObject: T {
        get {
            return results.lastObject() as! T
        }
    }

    init(results: RLMResults<AnyObject>) {
        let name = NSStringFromClass(T.self)
        assert(name == results.objectClassName, "Specified wrong generic class")

        self.results = results
    }

    func indexOfObject(_ object: T) -> Int {
        // RLMResults.index(of:) returns NSNotFound (== UInt.max) when the object isn't in the
        // collection. `Int(UInt.max)` TRAPS in Swift (overflow) — a hard crash, in Release too — which
        // happened on real devices when a just-rendered cell's message wasn't in the live Results (mid
        // update / filtered). Return -1 instead so callers can guard.
        let idx = results.index(of: object)
        if idx == UInt(bitPattern: NSNotFound) {
            return -1
        }
        return Int(idx)
    }

    func sortedResultsUsingProperty(_ property: String, ascending: Bool) -> Results<T> {
        let sortedResults = results.sortedResults(usingKeyPath: property, ascending: ascending)
        return Results<T>(results: sortedResults)
    }

    func sortedResultsUsingDescriptors(_ properties: Array<RLMSortDescriptor>) -> Results<T> {
        let sortedResults = results.sortedResults(using: properties)
        return Results<T>(results: sortedResults)
    }

    func addNotificationBlock(_ block: @escaping (ResultsChange<T>) -> Void) -> RLMNotificationToken {
        return results.addNotificationBlock { rlmResults, changes, error in
            // KHANDAQ (#90): always hop to a CLEAN main-runloop turn. An earlier attempt (#86) delivered
            // synchronously "when on the main thread", but Thread.isMainThread is also TRUE while the main
            // thread sits inside a dispatch_sync onto the OCTRealmManager queue (every message write does
            // this). Delivering synchronously there ran a UITableView begin/endUpdates nested inside that
            // write context and crashed with "invalid batch updates" (faulting queue: OCTRealmManager queue).
            // The stale-index problem the sync delivery tried to solve is instead handled robustly on the
            // CONSUMER side (ChatPrivateController reconciles indices vs the live count, else reloadData).
            DispatchQueue.main.async {
                block(Results.change(rlmResults, changes, error))
            }
        }
    }

    /// KHANDAQ (task 48): as addNotificationBlock, `heard` reading the results in their notification itself, before the
    /// hop (#90), and `block` given what it read with the change. A turn of the loop later a write on this thread may
    /// have moved them on: Realm delivers a notification at the latest as the next write begins, and objcTox writes a
    /// message that comes in two. A read after the hop then ran their whole query again on this thread, for each
    /// message that came. When the writes come one after another, the notification itself comes inside the next one's
    /// beginWriteTransaction, and the read of `heard` runs their query there, on this thread too: Realm promises no
    /// blocking work in reading the results it hands over only as long as no write is made on their thread. Inside that
    /// write `heard` reads the results alone: no write, no table, nothing of objcTox's managers (their queue is the one
    /// the write holds). Nil with an error.
    func addNotificationBlock<Heard>(heard: @escaping (Results<T>) -> Heard,
                                     _ block: @escaping (ResultsChange<T>, Heard?) -> Void) -> RLMNotificationToken {
        return results.addNotificationBlock { rlmResults, changes, error in
            let read = error == nil ? rlmResults.map { heard(Results<T>(results: $0)) } : nil
            DispatchQueue.main.async {
                block(Results.change(rlmResults, changes, error), read)
            }
        }
    }

    /// The change a notification of RLMResults tells of.
    private static func change(_ rlmResults: RLMResults<AnyObject>?, _ changes: RLMCollectionChange?,
                               _ error: Error?) -> ResultsChange<T> {
        if let error = error {
            return ResultsChange.error(error as NSError)
        }

        let results: Results<T>? = (rlmResults != nil) ? Results<T>(results: rlmResults!) : nil

        if let changes = changes {
            return ResultsChange.update(results,
                                        deletions: changes.deletions as! [Int],
                                        insertions: changes.insertions as! [Int],
                                        modifications: changes.modifications as! [Int])
        }

        return ResultsChange.initial(results)
    }

    subscript(index: Int) -> T {
        return results[UInt(index)] as! T
    }

    /// KHANDAQ (#40/#61): bounds-checked access. A live RLMResults (e.g. NGC group peers, refreshed
    /// from several sources) can shrink between a table's row-count and a cellForRow/didSelect call,
    /// and the force-subscript above traps on an out-of-range index. Returns nil instead of crashing.
    func object(at index: Int) -> T? {
        guard index >= 0, index < count else {
            return nil
        }
        return results[UInt(index)] as? T
    }

    /// KHANDAQ (task 48): the object of these results' Realm whose primary key is `key`, found by it, no query run; nil
    /// where there is none, as for a row that went.
    func object(forPrimaryKey key: String) -> T? {
        guard let object = T.object(in: results.realm, forPrimaryKey: key), !object.isInvalidated else {
            return nil
        }
        return object
    }

    func objects(with predicate: NSPredicate) -> Results<T> {
        let matching = results.objects(with: predicate)
        return Results<T>(results: matching)
    }

    /// KHANDAQ (02.12.2026): every object, in order, read in one traversal of the query; `count` and then
    /// `object(at:)` read a query that was not read yet twice.
    func allObjects() -> [T] {
        var objects: [T] = []
        var iterator = NSFastEnumerationIterator(results)
        while let next = iterator.next() {
            if let object = next as? T {
                objects.append(object)
            }
        }
        return objects
    }
}

