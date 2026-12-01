package com.easysubway.report.application.service;

import java.util.Objects;

final class FacilityReportPhotoAttachment {

	private final String fileName;
	private final String contentType;
	private final byte[] storedBytes;
	private final byte[] thumbnailBytes;
	private final String sha256;
	private final long sizeBytes;

	FacilityReportPhotoAttachment(
		String fileName,
		String contentType,
		byte[] storedBytes,
		byte[] thumbnailBytes,
		String sha256,
		long sizeBytes
	) {
		this.fileName = fileName;
		this.contentType = contentType;
		this.storedBytes = Objects.requireNonNull(storedBytes, "storedBytes").clone();
		this.thumbnailBytes = Objects.requireNonNull(thumbnailBytes, "thumbnailBytes").clone();
		this.sha256 = sha256;
		this.sizeBytes = sizeBytes;
	}

	String fileName() {
		return fileName;
	}

	String contentType() {
		return contentType;
	}

	byte[] storedBytes() {
		return storedBytes.clone();
	}

	byte[] thumbnailBytes() {
		return thumbnailBytes.clone();
	}

	String sha256() {
		return sha256;
	}

	long sizeBytes() {
		return sizeBytes;
	}
}
