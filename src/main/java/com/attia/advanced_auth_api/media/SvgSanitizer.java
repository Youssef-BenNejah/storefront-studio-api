package com.attia.advanced_auth_api.media;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Keeps an SVG usable as a logo or illustration but removes everything that can run code or fetch things:
 * scripts, foreign objects, event handlers, external references. DTDs and entities are refused while parsing.
 */
@Component
public class SvgSanitizer {
	private static final Set<String> BLOCKED_ELEMENTS = Set.of("script", "foreignobject", "iframe", "object",
			"embed", "audio", "video", "canvas", "handler", "listener", "set", "animate", "animatemotion",
			"animatetransform");

	public record Clean(byte[] data, int width, int height) {
	}

	public Clean sanitize(byte[] raw) {
		Document doc = parse(raw);
		Element root = doc.getDocumentElement();
		if (root == null || !"svg".equalsIgnoreCase(local(root))) {
			throw invalid("The file is not an SVG image");
		}
		clean(root);
		int[] size = size(root);
		try {
			TransformerFactory factory = TransformerFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			Transformer transformer = factory.newTransformer();
			transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
			transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			transformer.transform(new DOMSource(doc), new StreamResult(out));
			return new Clean(out.toByteArray(), size[0], size[1]);
		} catch (Exception ex) {
			throw invalid("The SVG could not be processed");
		}
	}

	private Document parse(byte[] raw) {
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setXIncludeAware(false);
			factory.setExpandEntityReferences(false);
			factory.setNamespaceAware(true);
			DocumentBuilder builder = factory.newDocumentBuilder();
			return builder.parse(new ByteArrayInputStream(raw));
		} catch (Exception ex) {
			throw invalid("The SVG is not valid or uses a DOCTYPE, which is not allowed");
		}
	}

	private void clean(Element element) {
		List<Node> remove = new ArrayList<>();
		NodeList children = element.getChildNodes();
		for (int i = 0; i < children.getLength(); i++) {
			Node child = children.item(i);
			if (child instanceof Element childElement) {
				if (BLOCKED_ELEMENTS.contains(local(childElement).toLowerCase(Locale.ROOT))) {
					remove.add(child);
				} else {
					clean(childElement);
				}
			} else if (child.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE) {
				remove.add(child);
			} else if (child.getNodeType() == Node.TEXT_NODE && "style".equalsIgnoreCase(local(element))
					&& unsafeCss(child.getNodeValue())) {
				child.setNodeValue("");
			}
		}
		remove.forEach(element::removeChild);
		NamedNodeMap attributes = element.getAttributes();
		List<String> drop = new ArrayList<>();
		for (int i = 0; i < attributes.getLength(); i++) {
			Node attribute = attributes.item(i);
			String name = attribute.getNodeName().toLowerCase(Locale.ROOT);
			String value = attribute.getNodeValue() == null ? "" : attribute.getNodeValue().trim();
			boolean link = name.equals("href") || name.endsWith(":href");
			if (name.startsWith("on") || (link && !(value.startsWith("#") || value.startsWith("data:image/")))
					|| unsafeCss(value)) {
				drop.add(attribute.getNodeName());
			}
		}
		drop.forEach(element::removeAttribute);
	}

	private static boolean unsafeCss(String value) {
		String v = value.toLowerCase(Locale.ROOT);
		return v.contains("javascript:") || v.contains("@import") || v.contains("expression(")
				|| v.matches("(?s).*url\\(\\s*['\"]?\\s*(https?:|//).*");
	}

	private static int[] size(Element root) {
		double w = length(root.getAttribute("width"));
		double h = length(root.getAttribute("height"));
		String[] box = root.getAttribute("viewBox").trim().split("[\\s,]+");
		if ((w <= 0 || h <= 0) && box.length == 4) {
			try {
				w = Double.parseDouble(box[2]);
				h = Double.parseDouble(box[3]);
			} catch (NumberFormatException ignored) {
				// keep the fallback below
			}
		}
		if (w <= 0 || h <= 0) {
			return new int[] {512, 512};
		}
		return new int[] {(int) Math.round(w), (int) Math.round(h)};
	}

	private static double length(String value) {
		try {
			return Double.parseDouble(value.replaceAll("[^0-9.]", ""));
		} catch (NumberFormatException ex) {
			return 0;
		}
	}

	private static String local(Node node) {
		return node.getLocalName() != null ? node.getLocalName() : node.getNodeName();
	}

	private static ApiException invalid(String message) {
		return new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ErrorCode.UNSUPPORTED_MEDIA, message);
	}
}
