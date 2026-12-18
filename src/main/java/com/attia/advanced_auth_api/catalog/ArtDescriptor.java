package com.attia.advanced_auth_api.catalog;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Mirror of {@code ArtDescriptor}: a generated illustration, or a real photo when {@code src} is set. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ArtDescriptor {
	private String kind;
	private int variant;
	private int view;
	private List<String> colors;
	private String src;
}
