
// 
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.synchronize;

import java.io.File;
import java.util.List;

import io.labber.kbadm.KBException;
import io.labber.kbadm.model.Document;

/**
 * 
 * @author john
 *
 */
public interface IDocumentSynchronizer {

	/**
	 * Synchronize a document into the store by name: validate the
	 * chunks that already exist in the vector store for the name and,
	 * when the document is not yet registered in the document store,
	 * insert the document row and the document chunk links. Returns
	 * the validated document.
	 *
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Document synchronizeDocument(
		String document
	) throws KBException;

	/**
	 * 
	 * @param file
	 * @throws KBException
	 */
	public void synchronize(
		File file
	) throws KBException;

	/**
	 * 
	 * @param file
	 * @throws KBException
	 */
	public void synchronize(
		String file
	) throws KBException;

	/**
	 * 
	 * @param files
	 * @throws KBException
	 */
	public void synchronize(
		List<File> files
	) throws KBException;

	/**
	 * 
	 * @param files
	 * @throws KBException
	 */
	public void synchronize(
		String[] files
	) throws KBException;

}
