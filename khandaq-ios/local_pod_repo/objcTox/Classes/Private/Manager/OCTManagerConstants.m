// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import "OCTManagerConstants.h"

NSString *const kOCTManagerErrorDomain = @"me.dvor.objcTox.OCTManagerErrorDomain";

// KHANDAQ (names, docs/NAMES.md §3.3): the own-name check the app installs; read and written under one lock.
static OCTOwnNameValidator sOwnNameValidator;

void OCTSetOwnNameValidator(OCTOwnNameValidator validator)
{
    @synchronized(kOCTManagerErrorDomain) {
        sOwnNameValidator = [validator copy];
    }
}

NSString *OCTValidatedOwnName(NSString *name)
{
    OCTOwnNameValidator validator;

    @synchronized(kOCTManagerErrorDomain) {
        validator = sOwnNameValidator;
    }

    if (! validator || ! name) {
        return name;
    }

    return validator(name);
}
