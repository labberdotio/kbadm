
// 
// Copyright (c) 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.model.rowmapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.RowMapper;

import io.labber.kbadm.model.Document;

/**
 * 
 * @author john
 *
 */
public class DocumentRowMapper implements RowMapper<Document> {

	@Override
	public Document mapRow(ResultSet rs, int rowNum) throws SQLException {

		Document document = new Document();

		document.setId(rs.getString("id"));
		document.setName(rs.getString("name"));
		document.setDescription(rs.getString("description"));

		document.setChunks(rs.getInt("chunks"));
		document.setTotal(rs.getInt("total"));
		document.setStatus(rs.getString("status"));
		document.setReason(rs.getString("reason"));

		document.setCreated(rs.getTimestamp("created"));
		document.setModified(rs.getTimestamp("modified"));
		document.setTimestamp(rs.getTimestamp("timestamp"));

		// The content hash and the tag list are optional columns on
		// schemas created before the import lifecycle; older rows
		// simply do not carry them.
		try {
			document.setSha256(rs.getString("sha256"));
		} catch( SQLException e ) {
			// The sha256 column is not in this schema.
		}
		try {
			String tags = rs.getString("tags");
			if( (tags != null) && !tags.trim().isEmpty() ) {
				List<String> tagList = new ArrayList<String>();
				for( String tag : tags.split(",") ) {
					if( !tag.trim().isEmpty() ) {
						tagList.add(tag.trim());
					}
				}
				document.setTags(tagList);
			}
		} catch( SQLException e ) {
			// The tags column is not in this schema.
		}

		// The organization retrieval scope are optional columns on
		// schemas created before the scope lifecycle; legacy rows
		// simply do not carry them and stay NULL.
		try {
			document.setKnowledgebase(rs.getString("knowledgebase"));
		} catch( SQLException e ) {
			// The knowledgebase column is not in this schema.
		}
		try {
			document.setOrganization(rs.getString("organization"));
		} catch( SQLException e ) {
			// The organization column is not in this schema.
		}

		return document;
	}

}
