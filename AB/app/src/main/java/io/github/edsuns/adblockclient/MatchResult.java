/*
 * Copyright (c) 2021 Edsuns
 * Licensed under LGPL-2.1. See licenses/AdblockAndroid-LICENSE.txt.
 * Java binding adapted for A B Browser.
 */
package io.github.edsuns.adblockclient;
public final class MatchResult {
 public final boolean shouldBlock;
 public final String matchedRule;
 public final String matchedExceptionRule;
 public MatchResult(boolean shouldBlock,String matchedRule,String matchedExceptionRule){this.shouldBlock=shouldBlock;this.matchedRule=matchedRule;this.matchedExceptionRule=matchedExceptionRule;}
 public boolean hasException(){return matchedExceptionRule!=null;}
}
