/************************************************************************************
 * Copyright (C) 2012-present E.R.P. Consultores y Asociados, C.A.                  *
 * Contributor(s): Yamel Senih ysenih@erpya.com                                     *
 * This program is free software: you can redistribute it and/or modify             *
 * it under the terms of the GNU General Public License as published by             *
 * the Free Software Foundation, either version 2 of the License, or                *
 * (at your option) any later version.                                              *
 * This program is distributed in the hope that it will be useful,                  *
 * but WITHOUT ANY WARRANTY; without even the implied warranty of                   *
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the                     *
 * GNU General Public License for more details.                                     *
 * You should have received a copy of the GNU General Public License                *
 * along with this program. If not, see <https://www.gnu.org/licenses/>.            *
 ************************************************************************************/
package org.spin.grpc.service;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.adempiere.core.domains.models.I_AD_ChangeLog;
import org.adempiere.core.domains.models.I_AD_Element;
import org.adempiere.core.domains.models.I_AD_PInstance;
import org.adempiere.core.domains.models.I_AD_WF_Process;
import org.adempiere.core.domains.models.I_CM_Chat;
import org.adempiere.core.domains.models.I_CM_ChatEntry;
import org.adempiere.exceptions.AdempiereException;
import org.compiere.model.MChangeLog;
import org.compiere.model.MChat;
import org.compiere.model.MChatEntry;
import org.compiere.model.MMenu;
import org.compiere.model.MPInstance;
import org.compiere.model.MRecentItem;
import org.compiere.model.MTab;
import org.compiere.model.MTable;
import org.compiere.model.MUser;
import org.compiere.model.MWindow;
import org.compiere.model.PO;
import org.compiere.model.Query;
import org.compiere.util.CLogger;
import org.compiere.util.DB;
import org.compiere.util.Env;
import org.compiere.util.Util;
import org.compiere.wf.MWFProcess;
import org.spin.backend.grpc.common.ProcessLog;
import org.spin.backend.grpc.logs.ConfidentialType;
import org.spin.backend.grpc.logs.EntityChat;
import org.spin.backend.grpc.logs.EntityLog;
import org.spin.backend.grpc.logs.ExistsChatEntriesRequest;
import org.spin.backend.grpc.logs.ExistsChatEntriesResponse;
import org.spin.backend.grpc.logs.ListChatEntriesRequest;
import org.spin.backend.grpc.logs.ListChatEntriesResponse;
import org.spin.backend.grpc.logs.ListEntityChatsRequest;
import org.spin.backend.grpc.logs.ListEntityChatsResponse;
import org.spin.backend.grpc.logs.ListEntityLogsRequest;
import org.spin.backend.grpc.logs.ListEntityLogsResponse;
import org.spin.backend.grpc.logs.ListProcessLogsRequest;
import org.spin.backend.grpc.logs.ListProcessLogsResponse;
import org.spin.backend.grpc.logs.ListRecentItemsRequest;
import org.spin.backend.grpc.logs.ListRecentItemsResponse;
import org.spin.backend.grpc.logs.ListUserActivitesRequest;
import org.spin.backend.grpc.logs.ListUserActivitesResponse;
import org.spin.backend.grpc.logs.ListWorkflowLogsRequest;
import org.spin.backend.grpc.logs.ListWorkflowLogsResponse;
import org.spin.backend.grpc.logs.LogsGrpc.LogsImplBase;
import org.spin.backend.grpc.logs.ModerationType;
import org.spin.backend.grpc.user_interface.ChatEntry;
import org.spin.backend.grpc.logs.RecentItem;
import org.spin.backend.grpc.wf.WorkflowProcess;
import org.spin.base.util.ConvertUtil;
import org.spin.base.util.WorkflowUtil;
import org.spin.log.LogsConvertUtil;
import org.spin.log.LogsServiceLogic;
import org.spin.service.grpc.authentication.SessionManager;
import org.spin.service.grpc.util.base.RecordUtil;
import org.spin.service.grpc.util.db.LimitUtil;
import org.spin.service.grpc.util.value.TextManager;
import org.spin.service.grpc.util.value.TimeManager;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;

/**
 * @author Edwin Betancourt, EdwinBetanc0urt@outlook.com, https://github.com/EdwinBetanc0urt
 * Service for backend of Logs
 */
public class LogsInfo extends LogsImplBase {
	/**	Logger			*/
	private CLogger log = CLogger.getCLogger(LogsInfo.class);
	
	@Override
	public void listProcessLogs(ListProcessLogsRequest request, StreamObserver<ListProcessLogsResponse> responseObserver) {
		try {
			if(request == null) {
				throw new AdempiereException("Process Activity Requested is Null");
			}
			log.fine("Object List Requested = " + request);
			ListProcessLogsResponse.Builder entityValueList = listProcessLogs(request);
			responseObserver.onNext(entityValueList.build());
			responseObserver.onCompleted();
		} catch (Exception e) {
			log.warning(e.getLocalizedMessage());
			e.printStackTrace();
			responseObserver.onError(
				Status.INTERNAL
					.withDescription(e.getLocalizedMessage())
					.withCause(e)
					.asRuntimeException()
			);
		}
	}



	@Override
	public void listEntityChats(ListEntityChatsRequest request,
			StreamObserver<ListEntityChatsResponse> responseObserver) {
		try {
			if(request == null) {
				throw new AdempiereException("Record Chats Requested is Null");
			}
			ListEntityChatsResponse.Builder entityValueList = convertEntityChats(request);
			responseObserver.onNext(entityValueList.build());
			responseObserver.onCompleted();
		} catch (Exception e) {
			log.warning(e.getLocalizedMessage());
			e.printStackTrace();
			responseObserver.onError(
				Status.INTERNAL
					.withDescription(e.getLocalizedMessage())
					.withCause(e)
					.asRuntimeException()
			);
		}
	}
	
	@Override
	public void listChatEntries(ListChatEntriesRequest request,
			StreamObserver<ListChatEntriesResponse> responseObserver) {
		try {
			if(request == null) {
				throw new AdempiereException("Chat Entries Requested is Null");
			}
			log.fine("Object List Requested = " + request);
			ListChatEntriesResponse.Builder entityValueList = convertChatEntries(request);
			responseObserver.onNext(entityValueList.build());
			responseObserver.onCompleted();
		} catch (Exception e) {
			log.warning(e.getLocalizedMessage());
			e.printStackTrace();
			responseObserver.onError(
				Status.INTERNAL
					.withDescription(e.getLocalizedMessage())
					.withCause(e)
					.asRuntimeException()
			);
		}
	}
	
	/**
	 * Convert request for process log to builder
	 * @param request
	 * @return
	 */
	private ListProcessLogsResponse.Builder listProcessLogs(ListProcessLogsRequest request) {
		String sql = null;
		List<Object> parameters = new ArrayList<>();
		if (request.getId() > 0) {
			sql = "AD_Process_ID = ?";
			parameters.add(request.getId());
		} else if(!Util.isEmpty(request.getTableName())) {
			MTable table = MTable.get(Env.getCtx(), request.getTableName());
			if(table == null
					|| table.getAD_Table_ID() == 0) {
				throw new AdempiereException("@AD_Table_ID@ @Invalid@");
			}
			int recordId = request.getRecordId();
			RecordUtil.validateRecordId(recordId, table.getAccessLevel());

			parameters.add(recordId);
			parameters.add(table.getAD_Table_ID());
			// TODO: Add AD_Tab.AD_Process_ID, AD_Column.AD_Process_ID
			sql = "Record_ID = ? AND EXISTS(SELECT 1 FROM AD_Table_Process WHERE AD_Table_ID = ? AND AD_Process_ID = AD_PInstance.AD_Process_ID)";
		} else if(request.getUserId() > 0) {
			parameters.add(request.getUserId());
			sql = "AD_User_ID = ?";
		} else if(request.getInstanceId() > 0) {
			parameters.add(request.getInstanceId());
			sql = "AD_PInstance_ID = ?";
		} else {
			parameters.add(SessionManager.getSessionUuid());
			sql = "EXISTS(SELECT 1 FROM AD_Session WHERE UUID = ? AND AD_Session_ID = AD_PInstance.AD_Session_ID)";
		}
		List<Integer> processInstanceList = new Query(
			Env.getCtx(),
			I_AD_PInstance.Table_Name,
			sql,
			null
		)
			.setParameters(parameters)
			.setOrderBy(I_AD_PInstance.COLUMNNAME_Created + " DESC")
			.getIDsAsList()
		;
		//	
		ListProcessLogsResponse.Builder builder = ListProcessLogsResponse.newBuilder();
		if (processInstanceList == null || processInstanceList.size() <= 0) {
			return builder;
		}
		//	Convert Process Instance
		for(Integer processInstanceId : processInstanceList) {
			MPInstance processInstance = new MPInstance(Env.getCtx(), processInstanceId, null);
			ProcessLog.Builder valueObject = LogsConvertUtil.convertProcessLog(processInstance);
			builder.addProcessLogs(valueObject.build());
		}
		builder.setRecordCount(
			processInstanceList.size()
		);
		//	Return
		return builder;
	}


	@Override
	public void listWorkflowLogs(ListWorkflowLogsRequest request,
			StreamObserver<ListWorkflowLogsResponse> responseObserver) {
		try {
			if(request == null) {
				throw new AdempiereException("Workflow Logs Requested is Null");
			}
			log.fine("Object List Requested = " + request);
			ListWorkflowLogsResponse.Builder entityValueList = listWorkflowLogs(request);
			responseObserver.onNext(entityValueList.build());
			responseObserver.onCompleted();
		} catch (Exception e) {
			log.warning(e.getLocalizedMessage());
			e.printStackTrace();
			responseObserver.onError(
				Status.INTERNAL
					.withDescription(e.getLocalizedMessage())
					.withCause(e)
					.asRuntimeException()
			);
		}
	}

	/**
	 * Convert request for workflow log to builder
	 * @param request
	 * @return
	 */
	private ListWorkflowLogsResponse.Builder listWorkflowLogs(ListWorkflowLogsRequest request) {
		// validate and get table
		final MTable table = RecordUtil.validateAndGetTable(
			request.getTableName()
		);
		StringBuffer whereClause = new StringBuffer();
		List<Object> parameters = new ArrayList<>();
		if(Util.isEmpty(request.getTableName(), true)) {
			throw new AdempiereException("@FillMandatory@ @AD_Table_ID@");
		}
		//	
		whereClause
			.append(I_AD_WF_Process.COLUMNNAME_AD_Table_ID).append(" = ?")
			.append(" AND ")
			.append(I_AD_WF_Process.COLUMNNAME_Record_ID).append(" = ?");
		//	Set parameters
		int id = request.getId();
		parameters.add(table.getAD_Table_ID());
		parameters.add(id);

		Query query = new Query(
			Env.getCtx(),
			I_AD_WF_Process.Table_Name,
			whereClause.toString(),
			null
		)
			.setParameters(parameters)
		;

		//	Get page and count
		String nexPageToken = null;
		int pageNumber = LimitUtil.getPageNumber(SessionManager.getSessionUuid(), request.getPageToken());
		int limit = LimitUtil.getPageSize(request.getPageSize());
		int offset = (pageNumber - 1) * limit;
		int count = query.count();
		if(count > offset && count > limit) {
			nexPageToken = LimitUtil.getPagePrefix(SessionManager.getSessionUuid()) + (pageNumber + 1);
		}

		ListWorkflowLogsResponse.Builder builder = ListWorkflowLogsResponse.newBuilder()
			.setRecordCount(count)
			.setNextPageToken(
				TextManager.getValidString(nexPageToken)
			)
		;

		List<MWFProcess> workflowProcessLogList = query
			.setLimit(limit, offset)
			.setOrderBy(I_AD_WF_Process.COLUMNNAME_Updated + " DESC")
			.<MWFProcess>list()
		;
		//	Convert Record Log
		for(MWFProcess workflowProcessLog : workflowProcessLogList) {
			WorkflowProcess.Builder valueObject = WorkflowUtil.convertWorkflowProcess(workflowProcessLog);
			builder.addWorkflowLogs(valueObject.build());
		}

		//	Return
		return builder;
	}



	@Override
	public void listEntityLogs(ListEntityLogsRequest request, StreamObserver<ListEntityLogsResponse> responseObserver) {
		try {
			if(request == null) {
				throw new AdempiereException("Record Logs Requested is Null");
			}
			ListEntityLogsResponse.Builder entityValueList = listEntityLogs(request);
			responseObserver.onNext(entityValueList.build());
			responseObserver.onCompleted();
		} catch (Exception e) {
			log.warning(e.getLocalizedMessage());
			e.printStackTrace();
			responseObserver.onError(
				Status.INTERNAL
					.withDescription(e.getLocalizedMessage())
					.withCause(e)
					.asRuntimeException()
			);
		}
	}

	/**
	 * Get the source record (table and record identifiers) of a view without key columns, as `RV_UnPosted`,
	 * where each row references to a record of other table with the columns `AD_Table_ID` and `Record_ID`.
	 * The row can not be loaded as a PO, because the PO needs a key column.
	 * @param table view without key columns
	 * @param uuid row identifier
	 * @return table identifier and record identifier, null if the view does not reference to other record
	 */
	private int[] getSourceRecord(MTable table, String uuid) {
		if (table.getColumn(I_AD_ChangeLog.COLUMNNAME_AD_Table_ID) == null
				|| table.getColumn(I_AD_ChangeLog.COLUMNNAME_Record_ID) == null) {
			return null;
		}
		final String sql = "SELECT " + I_AD_ChangeLog.COLUMNNAME_AD_Table_ID + ", " + I_AD_ChangeLog.COLUMNNAME_Record_ID
			+ " FROM " + table.getTableName()
			+ " WHERE " + I_AD_Element.COLUMNNAME_UUID + " = ?"
		;
		PreparedStatement pstmt = null;
		ResultSet rs = null;
		try {
			pstmt = DB.prepareStatement(sql, null);
			DB.setParameters(pstmt, Arrays.asList(uuid));
			rs = pstmt.executeQuery();
			if (rs.next()) {
				return new int[] { rs.getInt(1), rs.getInt(2) };
			}
		} catch (Exception e) {
			throw new AdempiereException(e);
		} finally {
			DB.close(rs, pstmt);
			rs = null;
			pstmt = null;
		}
		return null;
	}

	/**
	 * Convert request for record log to builder
	 * @param request
	 * @return
	 */
	private ListEntityLogsResponse.Builder listEntityLogs(ListEntityLogsRequest request) {
		// validate and get table
		MTable table = RecordUtil.validateAndGetTable(
			request.getTableName()
		);

		int recordId = request.getId();
		// the uuid is only used when the table has this column
		String uuid = table.getColumn(I_AD_Element.COLUMNNAME_UUID) == null ? null : request.getUuid();

		if (table.getKeyColumns().length <= 0) {
			// view without key columns, the logs belong to the source record
			int[] sourceRecord = Util.isEmpty(uuid, true) ? null : getSourceRecord(table, uuid);
			if (sourceRecord == null) {
				throw new AdempiereException("@Record_ID@ / @UUID@ @NotFound@");
			}
			table = RecordUtil.validateAndGetTable(
				MTable.getTableName(Env.getCtx(), sourceRecord[0])
			);
			recordId = sourceRecord[1];
			uuid = null;
		}

		// with many key columns, or only with the parent column, the identifier matches with other records
		final String[] keyColumns = table.getKeyColumns();
		final boolean isUniqueId = keyColumns.length == 1 && table.getColumn(keyColumns[0]).isKey();

		PO entity = null;
		if (!Util.isEmpty(uuid, true) && (!isUniqueId || recordId <= 0)) {
			entity = RecordUtil.getEntity(
				Env.getCtx(),
				table.getTableName(),
				uuid,
				recordId,
				null
			);
			// the change log only stores records with a single key
			recordId = entity != null && table.isSingleKey() ? entity.get_ID() : -1;
		} else {
			if (!RecordUtil.isValidId(recordId, table.getAccessLevel())) {
				throw new AdempiereException("@FillMandatory@ @Record_ID@ / @UUID@");
			}
			entity = RecordUtil.getEntity(
				Env.getCtx(),
				table.getTableName(),
				recordId,
				null
			);
		}
		if (entity == null) {
			throw new AdempiereException("@Record_ID@ / @UUID@ @NotFound@");
		}

		StringBuffer whereClause = new StringBuffer()
			.append(I_AD_ChangeLog.COLUMNNAME_AD_Table_ID).append(" = ?")
			.append(" AND ")
			.append(I_AD_ChangeLog.COLUMNNAME_Record_ID).append(" = ?")
		;
			//	Set parameters
		List<Object> parameters = new ArrayList<>();
		parameters.add(table.getAD_Table_ID());
		parameters.add(recordId);

		// An entity log (timeline card) groups every AD_ChangeLog row (one per
		// changed column) that shares the same AD_ChangeLog_ID, so pagination and
		// count must be done over the distinct change groups, not over the rows.
		List<Integer> changeLogIds = new ArrayList<>();
		StringBuilder groupsSql = new StringBuilder()
			.append("SELECT ").append(I_AD_ChangeLog.COLUMNNAME_AD_ChangeLog_ID)
			.append(" FROM ").append(I_AD_ChangeLog.Table_Name)
			.append(" WHERE ").append(whereClause)
			.append(" GROUP BY ").append(I_AD_ChangeLog.COLUMNNAME_AD_ChangeLog_ID)
			.append(" ORDER BY MAX(").append(I_AD_ChangeLog.COLUMNNAME_Updated).append(") DESC, ")
			.append(I_AD_ChangeLog.COLUMNNAME_AD_ChangeLog_ID).append(" DESC")
		;
		PreparedStatement pstmt = null;
		ResultSet rs = null;
		try {
			pstmt = DB.prepareStatement(groupsSql.toString(), null);
			DB.setParameters(pstmt, parameters);
			rs = pstmt.executeQuery();
			while (rs.next()) {
				changeLogIds.add(rs.getInt(1));
			}
		} catch (Exception e) {
			throw new AdempiereException(e);
		} finally {
			DB.close(rs, pstmt);
			rs = null;
			pstmt = null;
		}

		//	Get page and count
		String nexPageToken = null;
		int pageNumber = LimitUtil.getPageNumber(SessionManager.getSessionUuid(), request.getPageToken());
		int limit = LimitUtil.getPageSize(request.getPageSize());
		int offset = (pageNumber - 1) * limit;
		int count = changeLogIds.size();
		ListEntityLogsResponse.Builder builder = ListEntityLogsResponse.newBuilder()
			.setRecordCount(count)
		;
		if (count > offset + limit) {
			nexPageToken = LimitUtil.getPagePrefix(SessionManager.getSessionUuid()) + (pageNumber + 1);
		}
		builder.setNextPageToken(
			TextManager.getValidString(nexPageToken)
		);

		List<MChangeLog> recordLogList = new ArrayList<>();
		if (offset < count) {
			List<Integer> pageIds = changeLogIds.subList(offset, Math.min(offset + limit, count));
			StringBuilder pageWhereClause = new StringBuilder(whereClause)
				.append(" AND ").append(I_AD_ChangeLog.COLUMNNAME_AD_ChangeLog_ID).append(" IN (")
				.append(pageIds.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(",")))
				.append(")")
			;
			recordLogList = new Query(
				Env.getCtx(),
				I_AD_ChangeLog.Table_Name,
				pageWhereClause.toString(),
				null
			)
				.setParameters(parameters)
				.setOrderBy(I_AD_ChangeLog.COLUMNNAME_Updated + " DESC")
				.<MChangeLog>list()
			;
		}

		//	Convert Record Log
		List<EntityLog.Builder> recordsLogsBuilderList = LogsConvertUtil.convertRecordLog(recordLogList);

		recordsLogsBuilderList.forEach(recordLog -> {
			builder.addEntityLogs(recordLog);
		});

		// always include the creation (oldest) entry, regardless of the current page
		MChangeLog firstChangeLog = new Query(
			Env.getCtx(),
			I_AD_ChangeLog.Table_Name,
			whereClause.toString(),
			null
		)
			.setParameters(parameters)
			.setOrderBy(I_AD_ChangeLog.COLUMNNAME_Created + " ASC")
			.first()
		;
		if (firstChangeLog != null) {
			List<EntityLog.Builder> firstEntityLogBuilderList = LogsConvertUtil.convertRecordLog(
				Arrays.asList(firstChangeLog)
			);
			if (!firstEntityLogBuilderList.isEmpty()) {
				builder.setFirstEntityLog(
					firstEntityLogBuilderList.get(0)
				);
			}
		}

		// created by
		MUser createdUser = MUser.get(entity.getCtx(), entity.getCreatedBy());
		builder
			.setCreated(
				TimeManager.getProtoTimestampFromTimestamp(
					entity.getCreated()
				)
			)
			.setCreatedBy(
				createdUser.getAD_User_ID()
			)
			.setCreatedByName(
				TextManager.getValidString(
					createdUser.getName()
				)
			)
		;

		// updated by
		MUser updatedUser = MUser.get(entity.getCtx(), entity.getUpdatedBy());
		builder
			.setUpdated(
				TimeManager.getProtoTimestampFromTimestamp(
					entity.getUpdated()
				)
			)
			.setUpdatedBy(
				updatedUser.getAD_User_ID()
			)
			.setUpdatedByName(
				TextManager.getValidString(
					updatedUser.getName()
				)
			)
		;

		//	Return
		return builder;
	}



	@Override
	public void listRecentItems(ListRecentItemsRequest request, StreamObserver<ListRecentItemsResponse> responseObserver) {
		try {
			if(request == null) {
				throw new AdempiereException("Recent Items Requested is Null");
			}
			ListRecentItemsResponse.Builder entityValueList = listRecentItems(request);
			responseObserver.onNext(entityValueList.build());
			responseObserver.onCompleted();
		} catch (Exception e) {
			log.warning(e.getLocalizedMessage());
			e.printStackTrace();
			responseObserver.onError(
				Status.INTERNAL
					.withDescription(e.getLocalizedMessage())
					.withCause(e)
					.asRuntimeException()
			);
		}
	}

	/**
	 * Convert Recent Items
	 * @param request
	 * @return
	 */
	private ListRecentItemsResponse.Builder listRecentItems(ListRecentItemsRequest request) {
		ListRecentItemsResponse.Builder builder = ListRecentItemsResponse.newBuilder();

		List<MRecentItem> recentItemsList = MRecentItem.getFromUserAndRole(Env.getCtx());
		if(recentItemsList == null || recentItemsList.size() <= 0) {
			return builder;
		}
		for(MRecentItem recentItem : recentItemsList) {
			try {
				RecentItem.Builder recentItemBuilder = RecentItem.newBuilder()
					.setDisplayName(
						TextManager.getValidString(
							recentItem.getLabel()
						)
					)
				;
				String menuName = "";
				String menuDescription = "";
				int referenceId = 0;
				if(recentItem.getAD_Tab_ID() > 0) {
					MTab tab = MTab.get(Env.getCtx(), recentItem.getAD_Tab_ID());
					recentItemBuilder.setTabId(tab.getAD_Tab_ID());
					menuName = tab.getName();
					menuDescription = tab.getDescription();
					if(!Env.isBaseLanguage(Env.getCtx(), "")) {
						menuName = tab.get_Translation("Name");
						menuDescription = tab.get_Translation("Description");
					}
					//	Add Action
					recentItemBuilder.setAction(
						TextManager.getValidString(MMenu.ACTION_Window)
					);
				}
				if(recentItem.getAD_Window_ID() > 0) {
					MWindow window = MWindow.get(Env.getCtx(), recentItem.getAD_Window_ID());
					recentItemBuilder.setWindowId(window.getAD_Window_ID());
					menuName = window.getName();
					menuDescription = window.getDescription();
					referenceId = window.getAD_Window_ID();
					if(!Env.isBaseLanguage(Env.getCtx(), "")) {
						menuName = window.get_Translation("Name");
						menuDescription = window.get_Translation("Description");
					}
					//	Add Action
					recentItemBuilder.setAction(
						TextManager.getValidString(MMenu.ACTION_Window)
					);
				}
				if(recentItem.getAD_Menu_ID() > 0) {
					MMenu menu = MMenu.getFromId(Env.getCtx(), recentItem.getAD_Menu_ID());
					recentItemBuilder.setMenuId(menu.getAD_Menu_ID());
					menuName = menu.getName();
					menuDescription = menu.getDescription();
					if(!Env.isBaseLanguage(Env.getCtx(), "")) {
						menuName = menu.get_Translation("Name");
						menuDescription = menu.get_Translation("Description");
					}
					//	Add Action
					recentItemBuilder.setAction(
						TextManager.getValidString(
							menu.getAction()
						)
					);
					//	Supported actions
					if(!Util.isEmpty(menu.getAction())) {
						if(menu.getAction().equals(MMenu.ACTION_Form)) {
							if(menu.getAD_Form_ID() > 0) {
								referenceId = menu.getAD_Form_ID();
							}
						} else if(menu.getAction().equals(MMenu.ACTION_Window)) {
							if(menu.getAD_Window_ID() > 0) {
								referenceId = menu.getAD_Window_ID();
							}
						} else if(menu.getAction().equals(MMenu.ACTION_Process)
							|| menu.getAction().equals(MMenu.ACTION_Report)) {
							if(menu.getAD_Process_ID() > 0) {
								referenceId = menu.getAD_Process_ID();
							}
						} else if(menu.getAction().equals(MMenu.ACTION_SmartBrowse)) {
							if(menu.getAD_Browse_ID() > 0) {
								referenceId = menu.getAD_Browse_ID();
							}
						}
					}
				}
				//	Add time
				recentItemBuilder.setMenuName(
						TextManager.getValidString(menuName)
					)
					.setMenuDescription(
						TextManager.getValidString(menuDescription)
					)
					.setUpdated(
						TimeManager.getProtoTimestampFromTimestamp(
							recentItem.getUpdated()
						)
					)
					.setReferenceId(referenceId)
				;
				//	For uuid
				if(recentItem.getAD_Table_ID() != 0 && recentItem.getRecord_ID() != 0) {
					MTable table = MTable.get(Env.getCtx(), recentItem.getAD_Table_ID());
					if(table != null && table.getAD_Table_ID() != 0) {
						recentItemBuilder.setId(
							recentItem.getRecord_ID()
						)
							.setTableName(
								TextManager.getValidString(
									table.getTableName()
								)
							)
							.setTableId(
								recentItem.getAD_Table_ID()
							)
						;
					}
				}
				//	
				builder.addRecentItems(recentItemBuilder.build());
			} catch (Exception e) {
				e.printStackTrace();
				log.warning(e.getLocalizedMessage());
			}
		}
		builder.setRecordCount(recentItemsList.size());

		//	Return
		return builder;
	}


	/**
	 * Convert request for record chats to builder
	 * @param request
	 * @return
	 */
	private ListChatEntriesResponse.Builder convertChatEntries(ListChatEntriesRequest request) {
		if(request.getId() <= 0) {
			throw new AdempiereException("@CM_Chat_ID@ @NotFound@");
		}

		int id = request.getId();
		Query query = new Query(
			Env.getCtx(),
			I_CM_ChatEntry.Table_Name,
			I_CM_ChatEntry.COLUMNNAME_CM_Chat_ID + " = ?",
			null
		)
			.setParameters(id)
		;

		//	Get page and count
		String nexPageToken = null;
		int pageNumber = LimitUtil.getPageNumber(SessionManager.getSessionUuid(), request.getPageToken());
		int limit = LimitUtil.getPageSize(request.getPageSize());
		int offset = (pageNumber - 1) * limit;
		int count = query.count();
		if(count > offset && count > limit) {
			nexPageToken = LimitUtil.getPagePrefix(SessionManager.getSessionUuid()) + (pageNumber + 1);
		}
	
		List<MChatEntry> chatEntryList = query
			.setLimit(limit, offset)
			.<MChatEntry>list()
		;
		//	
		ListChatEntriesResponse.Builder builder = ListChatEntriesResponse.newBuilder()
			.setRecordCount(count)
			.setNextPageToken(
			TextManager.getValidString(nexPageToken)
		);

		//	Convert Record Log
		for(MChatEntry chatEntry : chatEntryList) {
			ChatEntry.Builder valueObject = ConvertUtil.convertChatEntry(chatEntry);
			builder.addChatEntries(valueObject.build());
		}
		//	Return
		return builder;
	}


	/**
	 * Convert request for record chats to builder
	 * @param request
	 * @return
	 */
	private ListEntityChatsResponse.Builder convertEntityChats(ListEntityChatsRequest request) {
		// validate and get table
		final MTable table = RecordUtil.validateAndGetTable(
			request.getTableName()
		);

		StringBuffer whereClause = new StringBuffer();
		List<Object> parameters = new ArrayList<>();
		//	
		whereClause
			.append(I_CM_Chat.COLUMNNAME_AD_Table_ID).append(" = ?")
			.append(" AND ")
			.append(I_CM_Chat.COLUMNNAME_Record_ID).append(" = ?")
		;
		//	Set parameters
		int id = request.getId();
		parameters.add(table.getAD_Table_ID());
		parameters.add(id);

		Query query = new Query(
			Env.getCtx(),
			I_CM_Chat.Table_Name,
			whereClause.toString(),
			null
		)
			.setParameters(parameters)
		;

		//	Get page and count
		String nexPageToken = null;
		int pageNumber = LimitUtil.getPageNumber(SessionManager.getSessionUuid(), request.getPageToken());
		int limit = LimitUtil.getPageSize(request.getPageSize());
		int offset = (pageNumber - 1) * limit;
		int count = query.count();
		if(count > offset && count > limit) {
			nexPageToken = LimitUtil.getPagePrefix(SessionManager.getSessionUuid()) + (pageNumber + 1);
		}

		List<MChat> chatList = query
			.setLimit(limit, offset)
			.<MChat>list()
		;
		//	
		ListEntityChatsResponse.Builder builder = ListEntityChatsResponse.newBuilder()
			.setRecordCount(count)
			.setNextPageToken(
				TextManager.getValidString(nexPageToken)
			)
		;

		//	Convert Record Log
		for(MChat chat : chatList) {
			EntityChat.Builder valueObject = convertRecordChat(chat);
			builder.addEntityChats(valueObject.build());
		}
		//	Return
		return builder;
	}
	
	/**
	 * Convert PO class from Record Chat process to builder
	 * @param recordChat
	 * @return
	 */
	private EntityChat.Builder convertRecordChat(MChat recordChat) {
		MTable table = MTable.get(recordChat.getCtx(), recordChat.getAD_Table_ID());
		EntityChat.Builder builder = EntityChat.newBuilder();
		builder.setChatId(
				recordChat.getCM_Chat_ID()
			)
			.setTableName(
				TextManager.getValidString(
					table.getTableName()
				)
			)
			.setId(
				recordChat.getRecord_ID()
			)
			.setDescription(
				TextManager.getValidString(
					recordChat.getDescription()
				)
			)
			.setLogDate(
				TimeManager.getProtoTimestampFromTimestamp(
					recordChat.getCreated()
				)
			)
		;
		if(recordChat.getCM_ChatType_ID() != 0) {
			builder.setChatTypeId(recordChat.getCM_Chat_ID());
		}

		if (recordChat.getCreatedBy() > 0) {
			MUser user = MUser.get(recordChat.getCtx(), recordChat.getCreatedBy());
			builder.setUserId(
					recordChat.getCreatedBy()
				)
				.setUserName(
					TextManager.getValidString(
						user.getName()
					)
				)
			;
		}

		//	Confidential Type
		if(!Util.isEmpty(recordChat.getConfidentialType())) {
			if(recordChat.getConfidentialType().equals(MChat.CONFIDENTIALTYPE_PublicInformation)) {
				builder.setConfidentialType(ConfidentialType.PUBLIC);
			} else if(recordChat.getConfidentialType().equals(MChat.CONFIDENTIALTYPE_PartnerConfidential)) {
				builder.setConfidentialType(ConfidentialType.PARTER);
			} else if(recordChat.getConfidentialType().equals(MChat.CONFIDENTIALTYPE_Internal)) {
				builder.setConfidentialType(ConfidentialType.INTERNAL);
			}
		}
		//	Moderation Type
		if(!Util.isEmpty(recordChat.getModerationType())) {
			if(recordChat.getModerationType().equals(MChat.MODERATIONTYPE_NotModerated)) {
				builder.setModerationType(ModerationType.NOT_MODERATED);
			} else if(recordChat.getModerationType().equals(MChat.MODERATIONTYPE_BeforePublishing)) {
				builder.setModerationType(ModerationType.BEFORE_PUBLISHING);
			} else if(recordChat.getModerationType().equals(MChat.MODERATIONTYPE_AfterPublishing)) {
				builder.setModerationType(ModerationType.AFTER_PUBLISHING);
			}
		}
		return builder;
	}



	@Override
	public void existsChatEntries(ExistsChatEntriesRequest request, StreamObserver<ExistsChatEntriesResponse> responseObserver) {
		try {
			if(request == null) {
				throw new AdempiereException("Exists Chat Entries Requested is Null");
			}
			ExistsChatEntriesResponse.Builder builder = existsChatEntries(request);
			responseObserver.onNext(builder.build());
			responseObserver.onCompleted();
		} catch (Exception e) {
			log.warning(e.getLocalizedMessage());
			e.printStackTrace();
			responseObserver.onError(
				Status.INTERNAL
					.withDescription(e.getLocalizedMessage())
					.withCause(e)
					.asRuntimeException()
			);
		}
	}

	private ExistsChatEntriesResponse.Builder existsChatEntries(ExistsChatEntriesRequest request) {
		// validate and get table
		final MTable table = RecordUtil.validateAndGetTable(
			request.getTableName()
		);

		// validate record
		int recordId = request.getRecordId();
		if (recordId < 0) {
			throw new AdempiereException("@Record_ID@ / @UUID@ @NotFound@");
		}
		final String whereClause = "EXISTS("
			+ "SELECT 1 FROM CM_Chat "
			+ "WHERE CM_Chat.CM_Chat_Id = CM_ChatEntry.CM_Chat_Id "
			+ "AND CM_Chat.Record_ID = ? "
			+ "AND CM_Chat.AD_Table_ID = ? "
			+ ")"
		;
		int recordCount = new Query(
			Env.getCtx(),
			I_CM_ChatEntry.Table_Name,
			whereClause,
			null
		)
			.setParameters(recordId, table.getAD_Table_ID())
			.count()
		;

		ExistsChatEntriesResponse.Builder builder = ExistsChatEntriesResponse.newBuilder()
			.setRecordCount(recordCount)
		;

		return builder;
	}



	@Override
	public void listUserActivites(ListUserActivitesRequest request, StreamObserver<ListUserActivitesResponse> responseObserver) {
		try {
			if(request == null) {
				throw new AdempiereException("List User Activities Requested is Null");
			}
			ListUserActivitesResponse.Builder builder = LogsServiceLogic.listUserActivites(request);
			responseObserver.onNext(builder.build());
			responseObserver.onCompleted();
		} catch (Exception e) {
			log.warning(e.getLocalizedMessage());
			e.printStackTrace();
			responseObserver.onError(Status.INTERNAL
				.withDescription(e.getLocalizedMessage())
				.withCause(e)
				.asRuntimeException()
			);
		}
	}

}
