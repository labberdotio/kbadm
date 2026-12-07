#!/usr/local/bin/python3.12
#
# Copyright (c) 2026, John Grundback
# All rights reserved.
#
"""
libsync.py - nightly library importer for the kbadm knowledge base.

Walks the FreeBSD NAS library tree and posts every included document
to the kbadm import endpoint, one file at a time, with its import
metadata: the path-derived tags, the file's own created (birth) and
modified timestamps, and the SHA-256 content hash. The API computes
the hash itself when it is absent; the document runs the full
lifecycle server-side. The script is stateless: every run fetches
the server's document list for the knowledge base and skips what is
already registered, so interrupted runs resume incrementally.

The script never needs the server to see the NAS file system and
never keeps local state beyond the server's own registry.

Dedup rules, checked before any upload:
  1. name + modified time matches a Complete registration  -> skip
     without reading the file (the ToSort re-import case),
  2. content hash matches a Complete registration          -> skip
     without uploading (the same content under another name),
  3. anything else                                         -> upload;
     the server reconciles drifted documents on its side.

Suggested nightly cron on the NAS (the script locks itself, so the
flock is belt and braces):

    0 3 * * * /usr/local/bin/python3.12 /root/libsync.py \
        --api http://localhost:8080/llm --kb library \
        --root /zall/library/Library >> /var/log/libsync.log 2>&1

Run it with --dry-run first to see what it would do.
"""

import argparse
import fcntl
import hashlib
import http.client
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

# The document types to import; everything else is ignored.
DEFAULT_EXTENSIONS = ["pdf", "doc", "docx", "odt", "rtf", "txt", "md"]

# Directories (by name, at any depth) that never belong in the
# knowledge base: man pages, backgrounds, comics, and media files.
DEFAULT_EXCLUDE_DIRS = ["Man", "Backgrounds", "Comics", "Media"]

# Suffixes that are never imported even inside an included tree.
DEFAULT_EXCLUDE_SUFFIXES = [".zip", ".gz"]

# Files larger than this are reported but not uploaded; the giant
# scanned magazine PDFs stay out until a deliberate decision.
DEFAULT_MAX_SIZE_MB = 100

# The multipart boundary; random enough to never collide.
BOUNDARY = "----kbadmlibsync7f3a9c2e1b"

CHUNK = 1 << 20  # 1 MiB read chunks while hashing and uploading


def parse_args():

	parser = argparse.ArgumentParser(
		description="Sync the NAS library into a kbadm knowledge base."
	)
	parser.add_argument(
		"--api",
		default=os.environ.get("KBADM_API", "http://localhost:8080/llm"),
		help="kbadm API base URL, context path included "
			"(default: $KBADM_API or http://localhost:8080/llm)"
	)
	parser.add_argument(
		"--kb",
		default=os.environ.get("KBADM_KB", "library"),
		help="the knowledge base name to import into (default: library)"
	)
	parser.add_argument(
		"--root",
		default="/zall/library/Library",
		help="the library root on the NAS"
	)
	parser.add_argument(
		"--dry-run",
		action="store_true",
		help="walk and report, upload nothing"
	)
	parser.add_argument(
		"--max-size-mb",
		type=int,
		default=DEFAULT_MAX_SIZE_MB,
		help="skip files larger than this many MiB (default: %(default)s)"
	)
	parser.add_argument(
		"--max-files",
		type=int,
		default=0,
		help="stop after uploading this many files, 0 for no limit"
	)
	parser.add_argument(
		"--only",
		default="",
		help="comma-separated list of top-level directories under the "
			"root to walk; empty walks everything"
	)
	parser.add_argument(
		"--verbose",
		action="store_true",
		help="log every file, including the skipped ones"
	)

	return parser.parse_args()


def acquire_lock():

	# One run at a time; a second concurrent run exits quietly.
	lock_path = os.path.join(
		os.environ.get("TMPDIR", "/tmp"),
		"libsync.lock"
	)
	handle = open(lock_path, "w")
	try:
		fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
	except OSError:
		print("libsync: another run holds the lock, exiting")
		sys.exit(0)
	return handle


def included(path, args):

	name = os.path.basename(path)

	# Dotfiles and dot directories never belong in the library.
	if name.startswith("."):
		return False

	suffix = os.path.splitext(name)[1].lower()

	for excluded in DEFAULT_EXCLUDE_SUFFIXES:
		if name.lower().endswith(excluded):
			return False

	extension = name.rsplit(".", 1)[-1].lower() if "." in name else ""

	return extension in [e.lower() for e in DEFAULT_EXTENSIONS]


def path_tags(root, path):

	# The path components between the root and the file become the
	# document's tags; the raw path itself is never stored.
	relative = os.path.relpath(os.path.dirname(path), root)

	if relative in (".", ""):
		return []

	return [part for part in relative.split(os.sep) if part]


def sha256_of(path):

	digest = hashlib.sha256()
	with open(path, "rb") as handle:
		while True:
			block = handle.read(CHUNK)
			if not block:
				break
			digest.update(block)

	return digest.hexdigest()


def file_times(path):

	stat = os.stat(path)

	modified = int(stat.st_mtime)

	# FreeBSD carries the birth time; other platforms fall back to
	# the modification time.
	created = getattr(stat, "st_birthtime", None)
	if created is None:
		created = stat.st_mtime

	return int(created), modified


def fetch_index(api, kb):

	# The server's document registry is the dedup index: every run
	# re-reads it, so the script keeps no local state.
	url = api.rstrip("/") + "/api/kbs/" + urllib.parse.quote(kb) + "/documents"

	with urllib.request.urlopen(url, timeout=60) as response:
		documents = json.load(response)

	hashes = set()
	versions = {}

	for document in documents:
		if document.get("status") != "Complete":
			continue
		sha = (document.get("sha256") or "").strip().lower()
		if sha:
			hashes.add(sha)
		modified = document.get("modified")
		if document.get("name") and modified:
			# The API renders timestamps as ISO strings; compare the
			# epoch seconds by re-parsing leniently.
			seconds = parse_epoch(modified)
			if seconds is not None:
				versions[document["name"]] = seconds

	return hashes, versions


def parse_epoch(value):

	# Accept an ISO timestamp string like "2024-11-02T08:30:00.000+00:00".
	try:
		from datetime import datetime
		text = value.replace("Z", "+00:00")
		return int(datetime.fromisoformat(text).timestamp())
	except ValueError:
		return None


def upload(api, kb, path, tags, created, modified, sha256):

	parsed = urllib.parse.urlparse(api.rstrip("/"))
	if parsed.scheme not in ("http", "https"):
		raise ValueError("the API URL must be http or https: " + api)

	target = parsed.path + "/import/" + urllib.parse.quote(kb)

	# The multipart body: the file part streams from disk so large
	# PDFs never sit in memory, then the metadata form fields and
	# the closing boundary follow. Every part after the first is
	# preceded by the CRLF that terminates the previous part's
	# last line, as the multipart grammar requires.
	def parts():
		yield ("--" + BOUNDARY + "\r\n"
			+ "Content-Disposition: form-data; name=\"file\"; filename=\""
			+ os.path.basename(path) + "\"\r\n"
			+ "Content-Type: application/octet-stream\r\n\r\n").encode("utf-8")
		with open(path, "rb") as handle:
			while True:
				block = handle.read(CHUNK)
				if not block:
					break
				yield block
		for name, value in [
			("tags", ",".join(tags)),
			("created", str(created)),
			("modified", str(modified)),
			("sha256", sha256),
		]:
			yield ("\r\n--" + BOUNDARY + "\r\n"
				+ "Content-Disposition: form-data; name=\"" + name + "\"\r\n"
				+ "\r\n" + value + "\r\n").encode("utf-8")
		yield ("\r\n--" + BOUNDARY + "--\r\n").encode("utf-8")

	# The file size is known but the total request length is not
	# worth computing, so the body goes out with chunked transfer
	# encoding, which Tomcat accepts for multipart uploads.
	if parsed.scheme == "https":
		connection = http.client.HTTPSConnection(
			parsed.hostname, parsed.port, timeout=1800
		)
	else:
		connection = http.client.HTTPConnection(
			parsed.hostname, parsed.port, timeout=1800
		)

	try:
		connection.putrequest("POST", target, skip_accept_encoding=True)
		connection.putheader(
			"Content-Type", "multipart/form-data; boundary=" + BOUNDARY
		)
		connection.putheader("Transfer-Encoding", "chunked")
		connection.endheaders()

		for block in parts():
			if block:
				connection.send(
					("%x\r\n" % len(block)).encode("ascii")
					+ block
					+ b"\r\n"
				)
		connection.send(b"0\r\n\r\n")

		response = connection.getresponse()
		payload = response.read()

		if response.status >= 400:
			raise RuntimeError(
				"HTTP " + str(response.status) + ": "
				+ payload.decode("utf-8", "replace")[:500]
			)

		return json.loads(payload)
	finally:
		connection.close()


def main():

	args = parse_args()

	lock = acquire_lock()

	root = os.path.abspath(args.root)
	if not os.path.isdir(root):
		print("libsync: root " + root + " does not exist")
		sys.exit(1)

	print("libsync: root " + root + " -> " + args.api + " kb " + args.kb
		+ (" (dry run)" if args.dry_run else ""))

	try:
		hashes, versions = fetch_index(args.api, args.kb)
		print("libsync: server registry holds " + str(len(hashes))
			+ " complete content hashes")
	except Exception as error:
		print("libsync: cannot read the server registry: " + str(error))
		sys.exit(1)

	uploaded = 0
	skipped = 0
	toosize = 0
	empty = 0
	failed = []

	for dirpath, dirnames, filenames in os.walk(root):

		# Prune the excluded directories in place.
		dirnames[:] = sorted(
			name for name in dirnames
			if (not name.startswith(".")) and (name not in DEFAULT_EXCLUDE_DIRS)
		)

		# With --only, walk just the listed top-level directories.
		if args.only and dirpath == root:
			keep = [o.strip() for o in args.only.split(",") if o.strip()]
			dirnames[:] = [name for name in dirnames if name in keep]

		for name in sorted(filenames):
			path = os.path.join(dirpath, name)

			if not included(path, args):
				continue

			tags = path_tags(root, path)
			created, modified = file_times(path)
			size = os.path.getsize(path)

			# Rule 1: name + modified time match, skip without
			# reading the file at all.
			registered = versions.get(name)
			if registered is not None and abs(registered - modified) < 1:
				skipped += 1
				if args.verbose:
					print("skip (registered) " + path)
				continue

			if size > args.max_size_mb * 1024 * 1024:
				toosize += 1
				print("skip (too large, " + str(size // (1024 * 1024))
					+ " MiB) " + path)
				continue

			if args.dry_run:
				print("would upload " + path + " tags="
					+ ",".join(tags))
				uploaded += 1
				continue

			if args.max_files > 0 and uploaded >= args.max_files:
				print("libsync: upload budget of " + str(args.max_files)
					+ " files reached, the rest waits for the next run")
				report(uploaded, skipped, toosize, empty, failed)
				return 0

			try:
				started = time.time()
				sha = sha256_of(path)

				# Rule 2: the same content is already registered
				# Complete under another name, skip the upload.
				if sha in hashes:
					skipped += 1
					if args.verbose:
						print("skip (same content) " + path)
					continue

				result = upload(
					args.api, args.kb, path,
					tags, created, modified, sha
				)

				elapsed = str(round(time.time() - started, 1))
				status = result.get("status")

				if status == "Complete":
					uploaded += 1
					print("uploaded " + path + " -> "
						+ str(result.get("action")) + " "
						+ str(status) + " (" + elapsed + "s)")
				elif (status == "Initial") and (
					result.get("action") == "ingested"
				):
					# The server extracted no text from the file
					# (a scanned PDF without OCR, say); nothing
					# was registered. Not a failure, but worth
					# reporting so the run stays honest.
					empty += 1
					print("empty (no extractable text) " + path
						+ " (" + elapsed + "s)")
				else:
					failed.append((path, str(status)
						+ ": " + str(result.get("reason"))))
					print("FAILED " + path + ": " + str(status)
						+ ": " + str(result.get("reason")))

			except Exception as error:
				failed.append((path, str(error)))
				print("FAILED " + path + ": " + str(error))

	report(uploaded, skipped, toosize, empty, failed)

	return 1 if failed else 0


def report(uploaded, skipped, toosize, empty, failed):

	print("libsync: uploaded " + str(uploaded)
		+ ", skipped " + str(skipped)
		+ ", too large " + str(toosize)
		+ ", empty " + str(empty)
		+ ", failed " + str(len(failed)))

	for path, reason in failed:
		print("  failed: " + path + " - " + reason)


if __name__ == "__main__":
	sys.exit(main())