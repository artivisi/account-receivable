package com.artivisi.accountreceivable.support;

import com.artivisi.accountreceivable.entity.Permission;

import java.util.EnumSet;
import java.util.Set;

/** Permission sets the tests give their users. The application itself has no such bundles. */
public final class Grants {

    public static final Set<Permission> VIEW = EnumSet.of(Permission.VIEW_RECEIVABLES);

    /** Everything on the receivables pages except parked payments. */
    public static final Set<Permission> STAFF = EnumSet.of(Permission.VIEW_RECEIVABLES,
            Permission.MANAGE_RECEIVABLES, Permission.RECORD_PAYMENT, Permission.CREDIT_AND_WRITE_OFF);

    public static final Set<Permission> CLIENT_CREDENTIALS = EnumSet.of(Permission.API_CLIENT_CREDENTIALS);

    private Grants() {
    }
}
