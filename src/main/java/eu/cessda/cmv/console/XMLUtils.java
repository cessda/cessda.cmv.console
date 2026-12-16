/*
 * Copyright © 2017-2025 CESSDA ERIC (support@cessda.eu)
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
package eu.cessda.cmv.console;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.net.URI;
import java.net.URISyntaxException;

public class XMLUtils {

    private static final String OAI_NAMESPACE_URI = "http://www.openarchives.org/OAI/2.0/";

    static DDIVersion discoverDDIVersion(Document document) {
        Element metadataElement = null;

        // Is this an OAI-PMH response
        var documentElement = document.getDocumentElement();
        if (OAI_NAMESPACE_URI.equals(documentElement.getNamespaceURI())) {
            var record = getRecordElement(document);
            if (record != null) {

                var metadata = getOAIElementByTagName(record, "metadata");
                if (metadata != null) {
                    metadataElement = getElementByTagName(metadata, "*", "*");
                }
            }
        } else {
            metadataElement = documentElement;
        }

        if (metadataElement != null) {
            var namespaceURI = metadataElement.getNamespaceURI();
            if (namespaceURI != null) {
                return DDIVersion.fromNamespace(namespaceURI);
            }
        }

        return null;
    }

    static boolean isDeletedRecord(Document document) {
        var documentElement = document.getDocumentElement();
        if (OAI_NAMESPACE_URI.equals(documentElement.getNamespaceURI())) {

            var record = getRecordElement(document);
            if (record != null) {

                var header = getOAIElementByTagName(record, "header");
                if (header != null) {

                    var status = header.getAttribute("status");
                    return "deleted".equalsIgnoreCase(status);
                }
            }
        }

        return false;
    }

    static URI extractURL(Document document) {
        // Only attempt extraction if the document element namespace is an OAI-PMH response
        if (OAI_NAMESPACE_URI.equals(document.getDocumentElement().getNamespaceURI())) {
            var requestElement = getOAIElementByTagName(document.getDocumentElement(), "request");
            if (requestElement != null) {
                try {
                    return new URI(requestElement.getTextContent().trim());
                } catch (URISyntaxException _) {
                    // ignore
                }
            }
        }

        return null;
    }

    private static Element getRecordElement(Document document) {
        // Is this an OAI-PMH response
        var documentElement = document.getDocumentElement();

        var getRecord = getOAIElementByTagName(documentElement, "GetRecord");
        if (getRecord != null) {
            return getOAIElementByTagName(getRecord, "record");
        }

        return null;
    }

    private static Element getOAIElementByTagName(Element sourceElement, String localName) {
        return getElementByTagName(sourceElement, OAI_NAMESPACE_URI, localName);
    }

    private static Element getElementByTagName(Element sourceElement, String namespaceURI, String localName) {
        var elements = sourceElement.getElementsByTagNameNS(namespaceURI, localName);
        if (elements.getLength() != 0) {
            return (Element) elements.item(0);
        } else {
            return null;
        }
    }
}
