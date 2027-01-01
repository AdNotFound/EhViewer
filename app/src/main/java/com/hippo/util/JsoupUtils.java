/*
 * Copyright 2016 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.hippo.util;

import androidx.annotation.Nullable;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Collector;
import org.jsoup.select.Evaluator;

public final class JsoupUtils {
    @Nullable
    public static Element getElementByClass(Document doc, String className) {
        return Collector.findFirst(new Evaluator.Class(className), doc);
    }

    @Nullable
    public static Element getElementByClass(Element element, String className) {
        return Collector.findFirst(new Evaluator.Class(className), element);
    }

    @Nullable
    public static Element getElementByTag(Element element, String tagName) {
        return Collector.findFirst(new Evaluator.Tag(tagName), element);
    }
}
